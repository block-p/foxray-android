package org.foxholers.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.VpnService;
import android.os.Build;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class FoxholeVpnService extends VpnService {
    static final String ACTION_CONNECT = "org.foxholers.app.CONNECT";
    static final String ACTION_DISCONNECT = "org.foxholers.app.DISCONNECT";
    static final String ACTION_STATE = "org.foxholers.app.VPN_STATE";
    static final String EXTRA_COUNTRY = "country";
    static final String EXTRA_COUNTRY_CODE = "country_code";
    static final String EXTRA_ERROR = "error";
    static final String EXTRA_ERROR_CODE = "error_code";
    private static final String CHANNEL = "vpn_status";
    private static final int NOTIFICATION_ID = 12;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ParcelFileDescriptor tunnel;
    private volatile boolean stopping;
    static volatile boolean connected;
    static volatile boolean starting;
    static volatile boolean disconnecting;
    static volatile boolean recovering;
    static volatile String activeCountry = "";
    static volatile String activeCountryCode = "";
    static volatile String activeIp = "";
    static volatile String activePlace = "";
    private static final java.util.concurrent.atomic.AtomicReference<String> PENDING_POOL_ERROR =
        new java.util.concurrent.atomic.AtomicReference<>();

    static String takePendingPoolErrorCode() {
        return PENDING_POOL_ERROR.getAndSet(null);
    }

    private static void setPendingPoolError(String errorCode) {
        PENDING_POOL_ERROR.set(errorCode);
    }
    static volatile String activeNetwork = "";
    static volatile long downloadBytes;
    static volatile long uploadBytes;
    static volatile long downloadRate;
    static volatile long uploadRate;
    static volatile long activeSinceMillis;
    static volatile Map<Integer, long[]> appTraffic = Collections.emptyMap();
    private long previousDownloadBytes;
    private long previousUploadBytes;
    private long previousTrafficSampleAt;
    private long recoveryStartedAt;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable monitorEngine = new Runnable() {
        @Override public void run() {
            if (!connected || stopping) return;
            String error;
            try { error = NativeCore.status(); }
            catch (Throwable ignored) { error = "The VPN engine stopped unexpectedly."; }
            boolean recoveringNow = "RECOVERING".equals(error);
            if (recoveringNow && recoveryStartedAt == 0) recoveryStartedAt = SystemClock.elapsedRealtime();
            if (!recoveringNow) recoveryStartedAt = 0;
            if (recoveringNow && SystemClock.elapsedRealtime() - recoveryStartedAt >= 180_000) {
                stopConnection("Connection lost after repeated reconnect attempts.");
            } else if (error != null && !error.isEmpty() && !recoveringNow) stopConnection(error);
            else {
                if (recovering != recoveringNow) {
                    recovering = recoveringNow;
                    updateNotification(recovering ? "Reconnecting · " + activeCountry : activeCountry);
                    broadcast(activeCountry, null, activeIp, activePlace, activeNetwork);
                    if (!recovering) refreshRecoveredIp();
                }
                sampleTraffic();
                main.postDelayed(this, 1500);
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        NativeCore.configureRegionCache(this);
        NativeCore.setUidResolver(this);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "VPN connection", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_DISCONNECT.equals(action)) {
            stopConnection(null);
            return START_NOT_STICKY;
        }
        boolean systemStart = SERVICE_INTERFACE.equals(action)
            || (action == null && Build.VERSION.SDK_INT >= 29 && isAlwaysOn());
        if (!ACTION_CONNECT.equals(action) && !systemStart) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (starting || connected || stopping) return START_NOT_STICKY;
        SharedPreferences preferences = getSharedPreferences("vpn_connection", MODE_PRIVATE);
        String requestedCountry = systemStart ? preferences.getString("country", "fastest")
            : intent.getStringExtra(EXTRA_COUNTRY);
        String country = requestedCountry == null ? "fastest" : requestedCountry;
        if (!systemStart) preferences.edit().putString("country", country).apply();
        startAsForeground("Connecting to Firefox VPN…");
        PENDING_POOL_ERROR.set(null);
        appTraffic = Collections.emptyMap();
        NativeCore.setStartCancelled(false);
        starting = true;
        worker.execute(() -> connect(country));
        return START_NOT_STICKY;
    }

    private void connect(String country) {
        try {
            if (stopping) return;
            JSONObject account = AccountVault.load(this);
            if (account == null || !account.optBoolean("verified")) {
                if (AccountBucketClient.isConfigured(this)) {
                    updateNotification("Fetching account…");
                    AccountBucketClient.Result claimed = AccountBucketClient.claimAccount(this, "service_connect", null);
                    if (claimed.ok && claimed.account != null) {
                        account = claimed.account;
                    } else {
                        boolean unavailable = AccountBucketClient.isPoolUnavailable(claimed);
                        stopConnection(claimed.message != null && !claimed.message.isEmpty()
                            ? claimed.message : "Open Foxray to get an account or sign in.",
                            unavailable ? claimed.errorCode : null);
                        return;
                    }
                } else {
                    stopConnection("Sign in to your Mozilla account first.");
                    return;
                }
            }
            SharedPreferences routing = getSharedPreferences("vpn_routing", MODE_PRIVATE);
            String routingRules = routing.getString("domain_rules", "");
            String validation = NativeCore.validateRoutingRules(routingRules);
            if (!"OK".equals(validation)) {
                stopConnection(validation != null && validation.startsWith("ERR:")
                    ? validation.substring(4) : "Could not validate routing rules.");
                return;
            }
            Builder builder = new Builder()
                .setSession("Foxray VPN")
                .setMtu(1500)
                .addAddress("198.18.0.1", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("198.18.0.2")
                .addAddress("fdfe:dcba:9876::1", 128)
                .addRoute("::", 0);
            boolean lockdown = Build.VERSION.SDK_INT >= 29 && isLockdownEnabled();
            for (String line : routingRules.split("\\R")) {
                String directive = line.split("#", 2)[0].trim();
                String[] fields = directive.isEmpty() ? new String[0] : directive.split("\\s+");
                if (lockdown && fields.length == 3 && "direct".equals(fields[1])) {
                    stopConnection("Remove Direct and IP bypass rules before using Android's Kill Switch.");
                    return;
                }
                if (fields.length >= 2 && "tun".equals(fields[0]) && "direct".equals(fields[1])) {
                    if (fields.length != 3) {
                        stopConnection("Invalid IP split-tunneling rule.");
                        return;
                    }
                    if (Build.VERSION.SDK_INT < 33) {
                        stopConnection("IP split tunneling requires Android 13 or later.");
                        return;
                    }
                    try {
                        builder.excludeRoute(parseNetworkPrefix(fields[2]));
                    } catch (Exception invalidPrefix) {
                        stopConnection("Invalid IP network in split-tunneling rules.");
                        return;
                    }
                }
            }
            if (routing.getBoolean("only_selected_apps", false)) {
                Set<String> selected = new HashSet<>(routing.getStringSet("selected_apps", Collections.emptySet()));
                int allowed = 0;
                for (String packageName : selected) {
                    if (packageName.equals(getPackageName())) continue;
                    try {
                        builder.addAllowedApplication(packageName);
                        allowed++;
                    } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
                }
                if (allowed == 0) {
                    stopConnection("Choose at least one installed app for split tunneling.");
                    return;
                }
            } else {
                builder.addDisallowedApplication(getPackageName());
            }
            if (Build.VERSION.SDK_INT >= 29) builder.setBlocking(false);
            if (stopping) return;
            tunnel = builder.establish();
            if (tunnel == null) {
                stopConnection("Android did not allow the VPN connection.");
                return;
            }
            String result = null;
            int maxAttempts = AccountVault.isBucketAccount(account) && AccountBucketClient.isConfigured(this) ? 3 : 1;
            for (int attempt = 0; attempt < maxAttempts; attempt++) {
                if (stopping) return;
                String sessionToken = account.optString("authToken", account.optString("sessionToken", ""));
                if (sessionToken.length() < 32 || sessionToken.length() > 8192) {
                    if (AccountVault.isBucketAccount(account) && attempt + 1 < maxAttempts) {
                        updateNotification("Switching account…");
                        AccountBucketClient.Result replaced = AccountBucketClient.reportAndReplaceAccount(
                            this, account.optString("accountId", ""), "invalid_401", "Invalid stored token");
                        if (replaced.ok && replaced.account != null) {
                            account = replaced.account;
                            continue;
                        }
                        if (AccountBucketClient.isPoolUnavailable(replaced)) {
                            stopConnection(replaced.message != null && !replaced.message.isEmpty()
                                ? replaced.message : "No shared account available. Sign in with your own Mozilla account.",
                                replaced.errorCode);
                            return;
                        }
                    }
                    stopConnection("Sign in to your Mozilla account again.");
                    return;
                }
                if (stopping) return;
                result = NativeCore.connect(sessionToken, country, routingRules, tunnel.getFd());
                sessionToken = "";
                if (result == null || !result.startsWith("ERR:")) break;
                String rawError = result.substring(4);
                String reportStatus = AccountBucketClient.classifyEngineError(rawError);
                if (reportStatus != null
                    && AccountVault.isBucketAccount(account)
                    && AccountBucketClient.isConfigured(this)
                    && attempt + 1 < maxAttempts) {
                    updateNotification("Switching account…");
                    AccountBucketClient.Result replaced = AccountBucketClient.reportAndReplaceAccount(
                        this,
                        account.optString("accountId", ""),
                        reportStatus,
                        AccountBucketClient.stripErrorTag(rawError)
                    );
                    if (replaced.ok && replaced.account != null) {
                        account = replaced.account;
                        continue;
                    }
                    if (AccountBucketClient.isPoolUnavailable(replaced)) {
                        stopConnection(replaced.message != null && !replaced.message.isEmpty()
                            ? replaced.message : "No shared account available. Sign in with your own Mozilla account.",
                            replaced.errorCode);
                        return;
                    }
                }
                break;
            }
            if (result == null || result.startsWith("ERR:")) {
                String error = result == null
                    ? "The VPN engine did not respond."
                    : AccountBucketClient.stripErrorTag(result.substring(4));
                stopConnection(error);
                return;
            }
            JSONObject status = new JSONObject(result);
            if (!status.optBoolean("ok")) {
                stopConnection("The VPN engine could not connect.");
                return;
            }
            main.post(() -> {
                if (stopping) return;
                String label = status.optString("country", "Connected");
                activeCountry = label;
                activeCountryCode = status.optString("countryCode", "");
                activeIp = status.optString("ip", "");
                activePlace = status.optString("place", "");
                activeNetwork = status.optString("network", "");
                activeSinceMillis = System.currentTimeMillis();
                downloadBytes = uploadBytes = downloadRate = uploadRate = 0;
                previousDownloadBytes = previousUploadBytes = 0;
                previousTrafficSampleAt = SystemClock.elapsedRealtime();
                connected = true;
                starting = false;
                PENDING_POOL_ERROR.set(null);
                updateNotification("Connected · " + label);
                broadcast(label, null, activeIp, activePlace, activeNetwork);
                main.postDelayed(monitorEngine, 1500);
            });
        } catch (Exception error) {
            stopConnection("Could not start the VPN. Check the connection and try again.");
        }
    }

    public int resolveConnectionOwnerUid(int protocol, String localIp, int localPort,
                                         String remoteIp, int remotePort) {
        if (Build.VERSION.SDK_INT < 29) return -1;
        try {
            ConnectivityManager connectivity = getSystemService(ConnectivityManager.class);
            if (connectivity == null) return -1;
            return connectivity.getConnectionOwnerUid(protocol,
                new InetSocketAddress(InetAddress.getByName(localIp), localPort),
                new InetSocketAddress(InetAddress.getByName(remoteIp), remotePort));
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private void startAsForeground(String text) {
        Notification notification = notification(text);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private static android.net.IpPrefix parseNetworkPrefix(String value) throws Exception {
        String[] parts = value.split("/", -1);
        if (parts.length != 2) throw new IllegalArgumentException("Missing prefix length");
        int prefix = Integer.parseInt(parts[1]);
        java.net.InetAddress address;
        int maxPrefix;
        if (parts[0].contains(":")) {
            if (!parts[0].matches("[0-9A-Fa-f:.]+")) throw new IllegalArgumentException("Invalid IPv6 address");
            address = java.net.InetAddress.getByName(parts[0]);
            maxPrefix = 128;
        } else {
            if (!parts[0].matches("[0-9.]+")) throw new IllegalArgumentException("Invalid IPv4 address");
            String[] octets = parts[0].split("\\.", -1);
            if (octets.length != 4) throw new IllegalArgumentException("Invalid IPv4 address");
            byte[] bytes = new byte[4];
            for (int i = 0; i < octets.length; i++) {
                int octet = Integer.parseInt(octets[i]);
                if (octet < 0 || octet > 255) throw new IllegalArgumentException("Invalid IPv4 octet");
                bytes[i] = (byte) octet;
            }
            address = java.net.InetAddress.getByAddress(bytes);
            maxPrefix = 32;
        }
        if (prefix < 0 || prefix > maxPrefix) throw new IllegalArgumentException("Invalid prefix length");
        return new android.net.IpPrefix(address, prefix);
    }

    private Notification notification(String text) {
        Intent disconnect = new Intent(this, FoxholeVpnService.class).setAction(ACTION_DISCONNECT);
        PendingIntent stop = PendingIntent.getService(this, 2, disconnect,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 1, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_vpn)
            .setContentTitle("Foxray VPN")
            .setContentText(text)
            .setContentIntent(content)
            .setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Disconnect", stop).build())
            .build();
    }

    private void updateNotification(String text) {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification(text));
    }

    private void stopConnection(String error) {
        stopConnection(error, null);
    }

    private void stopConnection(String error, String errorCode) {
        if (Looper.myLooper() != main.getLooper()) {
            main.post(() -> stopConnection(error, errorCode));
            return;
        }
        if (stopping) return;
        stopping = true;
        disconnecting = true;
        NativeCore.setStartCancelled(true);
        main.removeCallbacks(monitorEngine);
        connected = false;
        recovering = false;
        starting = false;
        activeCountry = activeCountryCode = activeIp = activePlace = activeNetwork = "";
        activeSinceMillis = 0;
        downloadBytes = uploadBytes = downloadRate = uploadRate = 0;
        appTraffic = Collections.emptyMap();
        if (errorCode != null && AccountBucketClient.isPoolUnavailableCode(errorCode)) {
            setPendingPoolError(errorCode);
        }
        broadcast(null, error, null, null, null, errorCode);
        worker.execute(() -> {
            try { NativeCore.disconnect(); } catch (Throwable ignored) {}
            ParcelFileDescriptor active = tunnel;
            tunnel = null;
            if (active != null) try { active.close(); } catch (Exception ignored) {}
            main.post(() -> {
                disconnecting = false;
                stopForeground(STOP_FOREGROUND_REMOVE);
                if (error != null) {
                    Notification failure = new Notification.Builder(this, CHANNEL)
                        .setSmallIcon(R.drawable.ic_vpn)
                        .setContentTitle("Foxray disconnected")
                        .setContentText(error)
                        .setAutoCancel(true)
                        .setContentIntent(PendingIntent.getActivity(this, 1,
                            new Intent(this, MainActivity.class),
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                        .build();
                    getSystemService(NotificationManager.class).notify(13, failure);
                }
                android.service.quicksettings.TileService.requestListeningState(this,
                    new android.content.ComponentName(this, FoxholeTileService.class));
                stopSelf();
                broadcast(null, null, null, null, null);
            });
        });
    }

    private void broadcast(String country, String error, String ip, String place, String network) {
        broadcast(country, error, ip, place, network, null);
    }

    private void broadcast(String country, String error, String ip, String place, String network, String errorCode) {
        Intent state = new Intent(ACTION_STATE).setPackage(getPackageName());
        android.service.quicksettings.TileService.requestListeningState(this,
            new android.content.ComponentName(this, FoxholeTileService.class));
        state.putExtra("connected", country != null);
        if (country != null) state.putExtra(EXTRA_COUNTRY, country);
        if (country != null) state.putExtra(EXTRA_COUNTRY_CODE, activeCountryCode);
        if (error != null) state.putExtra(EXTRA_ERROR, error);
        if (errorCode != null) state.putExtra(EXTRA_ERROR_CODE, errorCode);
        if (ip != null) state.putExtra("ip", ip);
        if (place != null) state.putExtra("place", place);
        if (network != null) state.putExtra("network", network);
        state.putExtra("download_bytes", downloadBytes);
        state.putExtra("upload_bytes", uploadBytes);
        state.putExtra("download_rate", downloadRate);
        state.putExtra("upload_rate", uploadRate);
        sendBroadcast(state);
    }

    private void refreshRecoveredIp() {
        ParcelFileDescriptor currentTunnel = tunnel;
        worker.execute(() -> {
            try {
                JSONObject info = new JSONObject(NativeCore.refreshIp());
                if (!info.has("ip")) return;
                main.post(() -> {
                    if (stopping || recovering || !connected || tunnel != currentTunnel) return;
                    activeIp = info.optString("ip", "");
                    activePlace = info.optString("place", "");
                    activeNetwork = info.optString("network", "");
                    broadcast(activeCountry, null, activeIp, activePlace, activeNetwork);
                });
            } catch (Exception ignored) {
                // IP metadata is optional after connectivity has already been verified.
            }
        });
    }

    private void sampleTraffic() {
        try {
            JSONObject sample = new JSONObject(NativeCore.traffic());
            long downloaded = sample.optLong("received");
            long uploaded = sample.optLong("sent");
            long now = SystemClock.elapsedRealtime();
            long elapsed = now - previousTrafficSampleAt;
            if (elapsed > 0) {
                downloadRate = Math.max(0, (downloaded - previousDownloadBytes) * 1000 / elapsed);
                uploadRate = Math.max(0, (uploaded - previousUploadBytes) * 1000 / elapsed);
            }
            previousDownloadBytes = downloaded;
            previousUploadBytes = uploaded;
            previousTrafficSampleAt = now;
            downloadBytes = downloaded;
            uploadBytes = uploaded;
            JSONArray apps = sample.optJSONArray("apps");
            Map<Integer, long[]> snapshot = new HashMap<>();
            if (apps != null) {
                for (int i = 0; i < apps.length(); i++) {
                    JSONObject app = apps.optJSONObject(i);
                    if (app == null) continue;
                    int uid = app.optInt("uid", -1);
                    if (uid < 0) continue;
                    snapshot.put(uid, new long[]{app.optLong("sent"), app.optLong("received")});
                }
            }
            appTraffic = Collections.unmodifiableMap(snapshot);
            broadcast(activeCountry, null, activeIp, activePlace, activeNetwork);
        } catch (Exception ignored) {}
    }

    @Override public void onRevoke() {
        stopConnection("Android stopped the VPN connection.");

    }

    @Override public void onDestroy() {
        stopConnection(null);
        try { NativeCore.setUidResolver(null); } catch (Throwable ignored) {}
        worker.shutdown();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return super.onBind(intent); }
}
