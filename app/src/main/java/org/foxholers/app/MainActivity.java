package org.foxholers.app;

import android.app.Activity;
import android.app.AppOpsManager;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.ConnectivityManager;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.ImageView;
import android.os.Bundle;
import android.net.VpnService;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService usageWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService updateWorker = Executors.newSingleThreadExecutor();
    private final List<Region> regions = new ArrayList<>();
    private LinearLayout list;
    private TextView current, ipTypeValue, ipValue, networkValue;
    private FrameLayout connect;
    private ImageView connectIcon;
    private TextView downloadRateValue, uploadRateValue, downloadTotalValue, uploadTotalValue;
    private LinearLayout updateCard, connectionCard, appUsageCard, appUsageBody, appUsageRows;
    private TextView updateTitle, updateSubtitle;
    private Button updateAction;
    private AppUpdater.ReleaseInfo availableUpdate;
    private AppUpdater.ReadyUpdate readyUpdate;
    private boolean updateStateLoaded;
    private boolean resumed;
    private static final String UPDATE_STORE = "app_update";
    private static final String PENDING_UPDATE = "pending_version";
    private AppUpdater.DownloadCancellation activeDownload;
    private ImageView accountButton, currentFlag, appUsageChevron, appUsageRefreshIcon, locationsRefreshIcon, ipRefreshIcon;
    private FrameLayout appUsageRefreshButton, locationsRefreshButton, ipRefreshButton;
    private ValueAnimator connectPulse;
    private ObjectAnimator appUsageRefreshAnimation, locationsRefreshAnimation, ipRefreshAnimation;
    private String selected;
    private String connectionState = "Disconnected";
    private String fullExitIp = "";
    private String currentFlagCode = "";
    private boolean busy;
    private boolean pinging;
    private boolean ipRevealed;
    private boolean appUsageExpanded;
    private boolean appUsageLoading;
    private boolean pendingConnect;
    private boolean receiverRegistered;
    private boolean notificationPrompted;
    private static final int SIGN_IN_REQUEST = 71;
    private static final int VPN_REQUEST = 72;
    private static final int NOTIFICATION_REQUEST = 73;
    private static final String STATE_PENDING_CONNECT = "pending_connect_after_login";

    private static final java.util.concurrent.atomic.AtomicLong NEXT_REGION_REFRESH = new java.util.concurrent.atomic.AtomicLong();
    private long regionRefreshId;

    private final BroadcastReceiver vpnReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            syncVpnState();
            String error = intent.getStringExtra(FoxholeVpnService.EXTRA_ERROR);
            if (error != null) Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
        }
    };

    private void syncVpnState() {
        boolean wasConnected = "Connected".equals(connectionState);
        if (FoxholeVpnService.connected) {
            String label = (FoxholeVpnService.recovering ? "Reconnecting · " : "")
                + FoxholeVpnService.activeCountry;
            if (!wasConnected || !label.equals(current.getText().toString())) {
                setConnectionHeader(label, FoxholeVpnService.activeCountryCode, true);
            }
            updateIp(FoxholeVpnService.activeIp, FoxholeVpnService.activePlace, FoxholeVpnService.activeNetwork);
            updateTraffic(FoxholeVpnService.downloadBytes, FoxholeVpnService.uploadBytes,
                FoxholeVpnService.downloadRate, FoxholeVpnService.uploadRate);
            if (!wasConnected) {
                if (busy) cancelRegionRefresh();
                load(false);
            }
        } else {
            setConnectionHeader(FoxholeVpnService.disconnecting ? "Disconnecting"
                : FoxholeVpnService.starting ? "Connecting" : "Disconnected", null, false);
            updateTraffic(0, 0, 0, 0);
        }
        syncLocationSelection();
    }

    private static final class Region {
        final String code, name;
        final boolean paid;
        long pingMillis = -1;
        Region(String code, String name, boolean paid) {
            this.code = code;
            this.name = name;
            this.paid = paid;
        }
    }

    private static final class FlagBackdrop extends Drawable {
        private final Bitmap bitmap;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF destination = new RectF();

        FlagBackdrop(Bitmap bitmap) {
            this.bitmap = bitmap;
            paint.setAlpha(50);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float scale = Math.max((float) bounds.width() / bitmap.getWidth(),
                (float) bounds.height() / bitmap.getHeight());
            float width = bitmap.getWidth() * scale;
            float height = bitmap.getHeight() * scale;
            destination.set(bounds.exactCenterX() - width / 2f, bounds.exactCenterY() - height / 2f,
                bounds.exactCenterX() + width / 2f, bounds.exactCenterY() + height / 2f);
            int save = canvas.save();
            canvas.clipRect(bounds);
            canvas.drawBitmap(bitmap, null, destination, paint);
            canvas.restoreToCount(save);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class AppUsageEntry {
        final String name, packageName;
        final long bytes;
        AppUsageEntry(String name, String packageName, long bytes) {
            this.name = name;
            this.packageName = packageName;
            this.bytes = bytes;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        NativeCore.configureRegionCache(this);
        pendingConnect = state != null && state.getBoolean(STATE_PENDING_CONNECT, false);
        getWindow().setStatusBarColor(0xff101311);
        getWindow().setNavigationBarColor(0xff101311);
        LinearLayout root = column();
        root.setPadding(dp(20), dp(14), dp(20), dp(12));
        root.setBackgroundColor(0xff101311);

        LinearLayout header = row();
        TextView logo = text("f", 20);
        logo.setTypeface(null, Typeface.BOLD);
        logo.setTextColor(0xff101311);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(shape(0xffa8ed68, 0xffa8ed68, 12));
        header.addView(logo, size(38, 38));
        TextView brand = text("foxray", 20);
        brand.setTypeface(null, Typeface.BOLD);
        android.text.SpannableString brandLabel = new android.text.SpannableString(
            "foxray  v" + AppUpdater.installedVersion(this));
        brandLabel.setSpan(new android.text.style.RelativeSizeSpan(0.55f), 9, brandLabel.length(), 0);
        brandLabel.setSpan(new android.text.style.ForegroundColorSpan(0xff929b94), 9, brandLabel.length(), 0);
        brand.setText(brandLabel);
        brand.setSingleLine(true);
        brand.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        brandParams.leftMargin = dp(12);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(brand, brandParams);
        ImageView splitApps = new ImageView(this);
        splitApps.setImageResource(R.drawable.ic_split);
        splitApps.setColorFilter(0xffa8ed68);
        splitApps.setPadding(dp(8), dp(8), dp(8), dp(8));
        splitApps.setContentDescription("Routing and split tunneling");
        splitApps.setTooltipText("Routing");
        splitApps.setFocusable(true);
        splitApps.setBackground(focusBackground(0xff191d1a, 0xff2a332d, 0xff29352d, 0xffa8ed68, 10));
        splitApps.setOnClickListener(v -> startActivity(new Intent(this, AppRoutingActivity.class)));
        LinearLayout.LayoutParams splitAppsParams = size(36, 34);
        splitAppsParams.rightMargin = dp(8);
        header.addView(splitApps, splitAppsParams);
        accountButton = new ImageView(this);
        accountButton.setImageResource(R.drawable.ic_account);
        accountButton.setColorFilter(0xffa8ed68);
        accountButton.setPadding(dp(8), dp(8), dp(8), dp(8));
        accountButton.setContentDescription("Mozilla account");
        accountButton.setTooltipText("Mozilla account");
        accountButton.setFocusable(true);
        accountButton.setBackground(focusBackground(0xff191d1a, 0xff2a332d, 0xff29352d, 0xffa8ed68, 10));
        accountButton.setOnClickListener(v -> accountAction());
        LinearLayout.LayoutParams accountButtonParams = size(36, 34);
        accountButtonParams.rightMargin = dp(8);
        header.addView(accountButton, accountButtonParams);

        root.addView(header);

        connectionCard = card();
        LinearLayout locationHeading = row();
        currentFlag = new ImageView(this);
        currentFlag.setScaleType(ImageView.ScaleType.FIT_CENTER);
        currentFlag.setBackground(shape(0xff202722, 0xff3d5940, 4));
        currentFlag.setClipToOutline(true);
        currentFlag.setVisibility(View.GONE);
        locationHeading.addView(currentFlag, size(26, 18));
        current = text("Not connected", 19);
        current.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams currentParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        currentParams.leftMargin = dp(8);
        locationHeading.addView(current, currentParams);
        connect = new FrameLayout(this);
        connect.setFocusable(true);
        connect.setOnClickListener(v -> onConnect());
        connectIcon = new ImageView(this);
        connectIcon.setImageResource(R.drawable.ic_power);
        connect.addView(connectIcon, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        LinearLayout.LayoutParams connectParams = size(58, 58);
        connectParams.leftMargin = dp(10);
        locationHeading.addView(connect, connectParams);
        connectionCard.addView(locationHeading);

        LinearLayout details = row();
        details.setPadding(dp(10), dp(4), dp(6), dp(4));
        details.setBackground(shape(0xff1d2a20, 0xff304a35, 12));
        LinearLayout ipColumn = column();
        ipTypeValue = text("IP", 10);
        ipTypeValue.setTextColor(0xff929b94);
        ipColumn.addView(ipTypeValue, size(-1, 14));
        ipValue = text("—", 13);
        ipValue.setSingleLine(true);
        ipValue.setEllipsize(TextUtils.TruncateAt.END);
        ipValue.setFocusable(true);
        ipValue.setGravity(Gravity.CENTER_VERTICAL);
        ipValue.setContentDescription("IP address hidden");
        ipValue.setOnClickListener(v -> toggleIpVisibility());
        ipColumn.addView(ipValue, size(-1, 20));
        details.addView(ipColumn, new LinearLayout.LayoutParams(0, dp(36), 1.2f));

        LinearLayout networkColumn = column();
        TextView networkLabel = text("Network", 10);
        networkLabel.setTextColor(0xff929b94);
        networkColumn.addView(networkLabel, size(-1, 14));
        networkValue = text("—", 12);
        networkValue.setSingleLine(true);
        networkValue.setEllipsize(TextUtils.TruncateAt.END);
        networkValue.setGravity(Gravity.CENTER_VERTICAL);
        networkColumn.addView(networkValue, size(-1, 20));
        details.addView(networkColumn, new LinearLayout.LayoutParams(0, dp(36), 1));

        ipRefreshButton = new FrameLayout(this);
        ipRefreshButton.setContentDescription("Refresh connection details");
        ipRefreshButton.setFocusable(true);
        ipRefreshButton.setBackground(focusBackground(0xff202722, 0xff2a332d, 0xff29352d, 0xffa8ed68, 9));
        ipRefreshButton.setOnClickListener(v -> refreshIp());
        ipRefreshIcon = new ImageView(this);
        ipRefreshIcon.setImageResource(R.drawable.ic_refresh);
        ipRefreshIcon.setColorFilter(0xffa8ed68);
        ipRefreshButton.addView(ipRefreshIcon,
            new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        LinearLayout.LayoutParams detailRefreshParams = size(30, 30);
        detailRefreshParams.leftMargin = dp(8);
        details.addView(ipRefreshButton, detailRefreshParams);
        LinearLayout.LayoutParams detailsParams = size(-1, 52);
        detailsParams.topMargin = dp(12);
        connectionCard.addView(details, detailsParams);

        updateCard = updateCard();
        updateCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams updateParams = size(-1, -2); updateParams.topMargin = dp(12);
        root.addView(updateCard, updateParams);

        LinearLayout.LayoutParams cardParams = size(-1, -2); cardParams.topMargin = dp(18);
        root.addView(connectionCard, cardParams);

        LinearLayout traffic = trafficCard();
        LinearLayout.LayoutParams trafficParams = size(-1, -2); trafficParams.topMargin = dp(10);
        root.addView(traffic, trafficParams);

        appUsageCard = appUsageCard();
        appUsageCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams appUsageParams = size(-1, -2);
        appUsageParams.topMargin = dp(8);
        root.addView(appUsageCard, appUsageParams);

        LinearLayout listHeader = row();
        TextView listTitle = text("VPN regions", 18);
        listTitle.setTypeface(null, Typeface.BOLD);
        listTitle.setGravity(Gravity.CENTER_VERTICAL);
        listHeader.addView(listTitle, new LinearLayout.LayoutParams(0, dp(42), 1));
        ImageView ping = new ImageView(this);
        ping.setImageResource(R.drawable.ic_ping);
        ping.setColorFilter(0xffa8ed68);
        ping.setPadding(dp(10), dp(9), dp(10), dp(9));
        ping.setContentDescription("Ping and sort locations");
        ping.setFocusable(true);
        ping.setBackground(focusBackground(0xff202722, 0xff2a332d, 0xff29352d, 0xffa8ed68, 10));
        ping.setOnClickListener(v -> pingLocations());
        listHeader.addView(ping, size(44, 42));
        locationsRefreshButton = new FrameLayout(this);
        locationsRefreshButton.setContentDescription("Refresh locations");
        locationsRefreshButton.setFocusable(true);
        locationsRefreshButton.setBackground(focusBackground(0xff202722, 0xff2a332d, 0xff29352d, 0xffa8ed68, 10));
        locationsRefreshButton.setOnClickListener(v -> {
            if (busy) cancelRegionRefresh();
            else load(true);
        });
        locationsRefreshIcon = new ImageView(this);
        locationsRefreshIcon.setImageResource(R.drawable.ic_refresh);
        locationsRefreshIcon.setColorFilter(0xffa8ed68);
        locationsRefreshButton.addView(locationsRefreshIcon,
            new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        LinearLayout.LayoutParams refreshParams = size(44, 42); refreshParams.leftMargin = dp(8);
        listHeader.addView(locationsRefreshButton, refreshParams);
        LinearLayout.LayoutParams listHeaderParams = size(-1, -2); listHeaderParams.topMargin = dp(12);
        root.addView(listHeader, listHeaderParams);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(shape(0xff191d1a, 0xff2a332d, 14));
        scroll.setClipToOutline(true);
        list = column();
        scroll.addView(list);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(-1, 0, 1); scrollParams.topMargin = dp(8);
        root.addView(scroll, scrollParams);
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        if (screenWidthDp > 760) {
            FrameLayout host = new FrameLayout(this);
            host.setBackgroundColor(0xff101311);
            host.addView(root, new FrameLayout.LayoutParams(dp(760), -1, Gravity.CENTER));
            SafeContent.set(this, host);
        } else {
            SafeContent.set(this, root);
        }
        if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            connect.requestFocus();
        }
        updateAccount();
        render();
        worker.execute(() -> {
            List<Region> cached = decodeRegions(NativeCore.regions(0));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!cached.isEmpty() && regions.isEmpty()) {
                    regions.addAll(cached);
                    render();
                }
                syncVpnState();
                if (!busy) load(false);
            });
        });
        checkForUpdate();
    }

    private LinearLayout updateCard() {
        LinearLayout view = row();
        view.setPadding(dp(14), dp(10), dp(12), dp(10));
        view.setBackground(shape(0xff1d2a20, 0xff4c7a56, 14));
        LinearLayout info = column();
        updateTitle = text("Update available", 14);
        updateTitle.setTypeface(null, Typeface.BOLD);
        updateTitle.setTextColor(0xffd7f5c4);
        info.addView(updateTitle, size(-1, -2));
        updateSubtitle = text("", 11);
        updateSubtitle.setTextColor(0xff9eb6a4);
        info.addView(updateSubtitle, size(-1, -2));
        view.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        updateAction = new Button(this);
        updateAction.setText("Update");
        updateAction.setTextSize(13);
        updateAction.setAllCaps(false);
        updateAction.setTextColor(0xff101311);
        updateAction.setBackground(focusBackground(0xffa8ed68, 0xffa8ed68, 0xffc3f58e, 0xffffffff, 10));
        updateAction.setPadding(dp(14), 0, dp(14), 0);
        updateAction.setOnClickListener(v -> startUpdate());
        LinearLayout.LayoutParams btnParams = size(-2, 36);
        btnParams.leftMargin = dp(10);
        view.addView(updateAction, btnParams);
        return view;
    }

    private void checkForUpdate() {
        updateWorker.execute(() -> {
            AppUpdater.ReadyUpdate saved = AppUpdater.findDownloadedUpdate(this);
            AppUpdater.ReleaseInfo deferred = AppUpdater.releaseForVersion(
                getSharedPreferences(UPDATE_STORE, MODE_PRIVATE).getString(PENDING_UPDATE, null));
            boolean pending = deferred != null && AppUpdater.isNewer(deferred.version, AppUpdater.installedVersion(this));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                readyUpdate = saved;
                updateStateLoaded = true;
                if (saved != null) showReadyUpdate();
                else if (pending) {
                    availableUpdate = deferred;
                    updateTitle.setText("Update available · v" + deferred.version);
                    updateSubtitle.setText("Allow installs from Foxray to continue.");
                    updateCard.setVisibility(View.VISIBLE);
                }
                resumePendingUpdate();
            });
            if (saved != null || pending) return;
            AppUpdater.ReleaseInfo info = AppUpdater.checkLatest(this);
            if (info == null) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                availableUpdate = info;
                if (activeDownload != null || readyUpdate != null) return;
                updateTitle.setText("Update available · v" + info.version);
                updateSubtitle.setText("Installed v" + AppUpdater.installedVersion(this));
                updateCard.setVisibility(View.VISIBLE);
            });
        });
    }

    private void showReadyUpdate() {
        updateTitle.setText("Update ready · v" + readyUpdate.version);
        updateSubtitle.setText("Downloaded. Ready to install.");
        updateAction.setText("Install");
        updateCard.setVisibility(View.VISIBLE);
    }

    private boolean requireInstallPermission(String version) {
        if (AppUpdater.canInstallPackages(this)) return true;
        boolean saved = getSharedPreferences(UPDATE_STORE, MODE_PRIVATE)
            .edit().putString(PENDING_UPDATE, version).commit();
        if (!saved) {
            Toast.makeText(this, "Could not save the update state.", Toast.LENGTH_LONG).show();
            return false;
        }
        updateSubtitle.setText("Allow installs from Foxray, then return.");
        try {
            startActivity(AppUpdater.unknownSourcesIntent(this));
        } catch (android.content.ActivityNotFoundException ignored) {
            Toast.makeText(this, "Open Android settings to allow installs from Foxray.", Toast.LENGTH_LONG).show();
        }
        return false;
    }

    private void resumePendingUpdate() {
        if (!updateStateLoaded || !resumed || activeDownload != null || !AppUpdater.canInstallPackages(this)) return;
        android.content.SharedPreferences prefs = getSharedPreferences(UPDATE_STORE, MODE_PRIVATE);
        AppUpdater.ReleaseInfo pending = AppUpdater.releaseForVersion(prefs.getString(PENDING_UPDATE, null));
        if (pending == null) return;
        prefs.edit().remove(PENDING_UPDATE).apply();
        if (readyUpdate != null && !AppUpdater.isNewer(pending.version, readyUpdate.version)) {
            installReadyUpdate();
        } else if (AppUpdater.isNewer(pending.version, AppUpdater.installedVersion(this))) {
            availableUpdate = pending;
            updateTitle.setText("Update available · v" + pending.version);
            updateCard.setVisibility(View.VISIBLE);
            startUpdate();
        }
    }

    private void startUpdate() {
        if (activeDownload != null) {
            activeDownload.cancel();
            activeDownload = null;
            updateAction.setText("Update");
            updateSubtitle.setText("Download cancelled");
            return;
        }
        if (readyUpdate != null && readyUpdate.apk.isFile()) {
            installReadyUpdate();
            return;
        }
        readyUpdate = null;
        if (availableUpdate == null || !requireInstallPermission(availableUpdate.version)) return;
        AppUpdater.DownloadCancellation download = new AppUpdater.DownloadCancellation();
        activeDownload = download;
        updateAction.setText("Cancel");
        updateSubtitle.setText("Downloading v" + availableUpdate.version + "…");
        AppUpdater.ReleaseInfo release = availableUpdate;
        updateWorker.execute(() -> {
            try {
                java.io.File apk = AppUpdater.downloadAndVerify(this, release, download, pct -> runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && activeDownload == download) {
                        updateSubtitle.setText("Downloading v" + release.version + " · " + pct + "%");
                    }
                }));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || activeDownload != download) return;
                    activeDownload = null;
                    readyUpdate = new AppUpdater.ReadyUpdate(release.version, apk);
                    showReadyUpdate();
                    if (resumed) installReadyUpdate();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || activeDownload != download) return;
                    activeDownload = null;
                    updateAction.setText("Retry");
                    String msg = error.getMessage() != null ? error.getMessage() : "Download failed";
                    updateSubtitle.setText(msg);
                    Toast.makeText(this, "Update failed: " + msg, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void installReadyUpdate() {
        if (readyUpdate == null || !readyUpdate.apk.isFile()
            || !requireInstallPermission(readyUpdate.version)) return;
        getSharedPreferences(UPDATE_STORE, MODE_PRIVATE).edit().remove(PENDING_UPDATE).apply();
        try {
            startActivity(AppUpdater.installIntent(this, readyUpdate.apk));
        } catch (android.content.ActivityNotFoundException ignored) {
            Toast.makeText(this, "Android's package installer is unavailable.", Toast.LENGTH_LONG).show();
        }
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL); return view;
    }
    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this); view.setGravity(Gravity.CENTER_VERTICAL); return view;
    }
    private LinearLayout.LayoutParams size(int w, int h) {
        return new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h));
    }
    private GradientDrawable shape(int color, int border, int radius) {
        GradientDrawable view = new GradientDrawable(); view.setColor(color);
        view.setCornerRadius(dp(radius)); view.setStroke(dp(1), border); return view;
    }
    private StateListDrawable focusBackground(int normal, int normalBorder, int focused,
                                               int focusedBorder, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, shape(focused, focusedBorder, radius));
        states.addState(new int[]{android.R.attr.state_focused}, shape(focused, focusedBorder, radius));
        states.addState(new int[]{}, shape(normal, normalBorder, radius));
        return states;
    }
    private LinearLayout card() {
        LinearLayout view = column(); view.setPadding(dp(16), dp(14), dp(16), dp(14));
        view.setBackground(shape(0xff191d1a, 0xff2a332d, 16)); return view;
    }
    private LinearLayout trafficCard() {
        LinearLayout view = card();
        TextView title = text("Traffic", 12);
        title.setTextColor(0xff929b94);
        view.addView(title);
        LinearLayout values = row();
        values.addView(trafficColumn("Download", true), new LinearLayout.LayoutParams(0, -2, 1));
        values.addView(trafficColumn("Upload", false), new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams valuesParams = size(-1, -2); valuesParams.topMargin = dp(6);
        view.addView(values, valuesParams);
        return view;
    }

    private LinearLayout appUsageCard() {
        LinearLayout view = card();
        LinearLayout heading = row();
        TextView title = text("App data usage", 14);
        title.setTypeface(null, Typeface.BOLD);
        heading.addView(title, new LinearLayout.LayoutParams(0, dp(32), 1));
        appUsageRefreshButton = new FrameLayout(this);
        appUsageRefreshButton.setFocusable(true);
        appUsageRefreshButton.setClickable(true);
        appUsageRefreshButton.setContentDescription("Refresh app usage");
        appUsageRefreshIcon = new ImageView(this);
        appUsageRefreshIcon.setImageResource(R.drawable.ic_refresh);
        appUsageRefreshIcon.setColorFilter(0xff929b94);
        FrameLayout.LayoutParams refreshIconParams = new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER);
        appUsageRefreshButton.addView(appUsageRefreshIcon, refreshIconParams);
        heading.addView(appUsageRefreshButton, size(36, 36));
        appUsageRefreshButton.setOnClickListener(v -> {
            if (!appUsageExpanded) toggleAppUsage();
            else loadAppUsage();
        });

        appUsageChevron = new ImageView(this);
        appUsageChevron.setImageResource(R.drawable.ic_expand);
        appUsageChevron.setColorFilter(0xff929b94);
        heading.addView(appUsageChevron, size(24, 24));
        heading.setFocusable(true);
        heading.setContentDescription("Show per-app data usage");
        heading.setOnClickListener(v -> toggleAppUsage());
        view.addView(heading);

        appUsageBody = column();
        appUsageBody.setVisibility(View.GONE);
        TextView note = text("Last 24 h · upload + download · VPN and direct traffic.", 10);
        note.setTextColor(0xff929b94);
        LinearLayout.LayoutParams noteParams = size(-1, -2);
        noteParams.topMargin = dp(4);
        appUsageBody.addView(note, noteParams);

        ScrollView usageScroll = new ScrollView(this);
        usageScroll.setFillViewport(false);
        usageScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout.LayoutParams usageScrollParams = size(-1, 180);
        usageScrollParams.topMargin = dp(6);
        appUsageRows = column();
        appUsageRows.setPadding(0, dp(4), 0, 0);
        usageScroll.addView(appUsageRows);
        appUsageBody.addView(usageScroll, usageScrollParams);
        view.addView(appUsageBody);
        return view;
    }

    private View trafficColumn(String label, boolean download) {
        LinearLayout column = column();
        LinearLayout heading = row();
        ImageView icon = new ImageView(this);
        icon.setImageResource(download ? R.drawable.ic_download : R.drawable.ic_upload);
        icon.setColorFilter(0xffa8ed68);
        heading.addView(icon, size(14, 14));
        TextView caption = text(label, 11);
        caption.setTextColor(0xff929b94);
        LinearLayout.LayoutParams captionParams = size(-2, 20);
        captionParams.leftMargin = dp(5);
        caption.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(caption, captionParams);
        column.addView(heading);
        TextView rate = text("0 B/s", 15);
        rate.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams rateParams = size(-1, -2); rateParams.topMargin = dp(2);
        column.addView(rate, rateParams);
        TextView total = text("0 B total", 10);
        total.setTextColor(0xff929b94);
        LinearLayout.LayoutParams totalParams = size(-1, -2); totalParams.topMargin = dp(1);
        column.addView(total, totalParams);
        if (download) { downloadRateValue = rate; downloadTotalValue = total; }
        else { uploadRateValue = rate; uploadTotalValue = total; }
        return column;
    }

    private void setConnectionHeader(String label, String countryCode, boolean isConnected) {
        connectionState = isConnected ? "Connected" : label;
        if (isConnected) {
            current.setText(label);
            if (countryCode != null && countryCode.matches("(?i)[a-z]{2}")) {
                if (!countryCode.equalsIgnoreCase(currentFlagCode)) {
                    try (java.io.InputStream in = getAssets().open("wideflags/" + countryCode.toLowerCase(Locale.ROOT) + ".png")) {
                        currentFlag.setImageDrawable(android.graphics.drawable.Drawable.createFromStream(in, null));
                        currentFlagCode = countryCode;
                    } catch (java.io.IOException ignored) { currentFlagCode = ""; }
                }
                boolean showFlag = !currentFlagCode.isEmpty();
                currentFlag.setVisibility(showFlag ? View.VISIBLE : View.GONE);
                currentFlag.setContentDescription(showFlag ? label + " flag" : null);
                LinearLayout.LayoutParams titleParams = (LinearLayout.LayoutParams) current.getLayoutParams();
                titleParams.leftMargin = showFlag ? dp(8) : 0;
                current.setLayoutParams(titleParams);
            } else {
                currentFlag.setVisibility(View.GONE);
                currentFlagCode = "";
                LinearLayout.LayoutParams titleParams = (LinearLayout.LayoutParams) current.getLayoutParams();
                titleParams.leftMargin = 0;
                current.setLayoutParams(titleParams);
            }
            appUsageCard.setVisibility(View.VISIBLE);
        } else {
            current.setText("Connecting".equals(label) ? "Connecting…"
                : "Disconnecting".equals(label) ? "Disconnecting…" : "Not connected");
            currentFlag.setVisibility(View.GONE);
            currentFlagCode = "";
            LinearLayout.LayoutParams titleParams = (LinearLayout.LayoutParams) current.getLayoutParams();
            titleParams.leftMargin = 0;
            current.setLayoutParams(titleParams);
            fullExitIp = "";
            ipRevealed = false;
            updateIp(null, null, null);
            appUsageExpanded = false;
            appUsageBody.setVisibility(View.GONE);
            appUsageChevron.setRotation(0);
            appUsageCard.setVisibility(View.GONE);
        }
        setIpRefreshEnabled(isConnected);
        setConnectionCardBackground(isConnected ? countryCode : null);
        updateConnectButton();
    }

    private void setConnectionCardBackground(String countryCode) {
        GradientDrawable base = shape(0xff191d1a, 0xff2a332d, 16);
        if (connectionCard == null || countryCode == null || !countryCode.matches("(?i)[a-z]{2}")) {
            if (connectionCard != null) connectionCard.setBackground(base);
            return;
        }
        try (java.io.InputStream in = getAssets().open("wideflags/" + countryCode.toLowerCase(Locale.ROOT) + ".png")) {
            Bitmap bitmap = BitmapFactory.decodeStream(in);
            if (bitmap == null) throw new java.io.IOException("Invalid flag image");
            FlagBackdrop watermark = new FlagBackdrop(bitmap);
            GradientDrawable border = new GradientDrawable();
            border.setColor(Color.TRANSPARENT);
            border.setCornerRadius(dp(16));
            border.setStroke(dp(1), 0xff2a332d);
            LayerDrawable background = new LayerDrawable(new Drawable[]{base, watermark, border});
            background.setLayerWidth(1, -1);
            background.setLayerHeight(1, -1);
            background.setLayerGravity(1, Gravity.FILL);
            connectionCard.setBackground(background);
            connectionCard.setClipToOutline(true);
        } catch (java.io.IOException | RuntimeException error) {
            connectionCard.setBackground(base);
        }
    }

    private void updateConnectButton() {
        if (connect == null) return;
        boolean connecting = "Connecting".equals(connectionState) || FoxholeVpnService.starting;
        boolean connected = "Connected".equals(connectionState);
        boolean disconnecting = FoxholeVpnService.disconnecting || "Disconnecting".equals(connectionState);
        connect.setEnabled(!disconnecting);
        boolean emphasized = connected || connecting;
        int background = emphasized ? 0xffa8ed68 : 0xff202722;
        int foreground = emphasized ? 0xff101311 : 0xffa8ed68;
        connectIcon.setColorFilter(foreground);
        connect.setBackground(focusBackground(background, emphasized ? 0xffa8ed68 : 0xff3b5a3a,
            emphasized ? 0xffbdff89 : 0xff29352d, emphasized ? Color.WHITE : 0xffa8ed68, 40));
        connect.setContentDescription(disconnecting ? "Disconnecting VPN"
            : connecting ? "Cancel VPN connection"
            : connected ? "Disconnect VPN" : "Connect to VPN");
        if (connecting) {
            if (connectPulse == null) {
                connectPulse = ValueAnimator.ofFloat(1f, 1.08f);
                connectPulse.setDuration(650);
                connectPulse.setRepeatMode(ValueAnimator.REVERSE);
                connectPulse.setRepeatCount(ValueAnimator.INFINITE);
                connectPulse.addUpdateListener(animation -> {
                    if (connectIcon != null) {
                        float scale = (float) animation.getAnimatedValue();
                        connectIcon.setScaleX(scale);
                        connectIcon.setScaleY(scale);
                    }
                });
            }
            if (!connectPulse.isStarted()) connectPulse.start();
        } else {
            if (connectPulse != null) connectPulse.cancel();
            connectIcon.setScaleX(1f);
            connectIcon.setScaleY(1f);
        }
    }

    private ObjectAnimator refreshRotation(ImageView icon, ObjectAnimator animation, boolean running) {
        if (icon == null) return animation;
        if (running) {
            if (animation == null) {
                animation = ObjectAnimator.ofFloat(icon, View.ROTATION, 0f, 360f);
                animation.setDuration(900);
                animation.setRepeatCount(ValueAnimator.INFINITE);
            }
            if (!animation.isStarted()) animation.start();
        } else {
            if (animation != null) animation.cancel();
            icon.setRotation(0f);
        }
        return animation;
    }

    private void setLocationsLoading(boolean loading) {
        locationsRefreshButton.setContentDescription(loading ? "Cancel region refresh" : "Refresh locations");
        locationsRefreshAnimation = refreshRotation(locationsRefreshIcon, locationsRefreshAnimation, loading);
    }

    private void setIpRefreshEnabled(boolean enabled) {
        if (ipRefreshButton != null) {
            ipRefreshButton.setEnabled(enabled);
            ipRefreshIcon.setAlpha(enabled ? 1f : 0.38f);
        }
    }

    private void updateIp(String ip, String place, String network) {
        fullExitIp = ip == null ? "" : ip.trim();
        ipRevealed = false;
        if (fullExitIp.isEmpty()) {
            ipTypeValue.setText("IP");
            ipValue.setText("—");
            ipValue.setEnabled(false);
            ipValue.setContentDescription("No exit IP");
        } else if (fullExitIp.contains(":")) {
            ipTypeValue.setText("IPv6");
            ipValue.setEnabled(true);
            ipValue.setText(maskIp(fullExitIp));
            ipValue.setContentDescription("IPv6 address hidden. Tap to reveal.");
        } else if (fullExitIp.matches("[0-9.]+") && fullExitIp.split("\\.").length == 4) {
            ipTypeValue.setText("IPv4");
            ipValue.setEnabled(true);
            ipValue.setText(maskIp(fullExitIp));
            ipValue.setContentDescription("IPv4 address hidden. Tap to reveal.");
        } else {
            ipTypeValue.setText("IP");
            ipValue.setEnabled(true);
            ipValue.setText("********");
            ipValue.setContentDescription("IP address hidden. Tap to reveal.");
        }
        networkValue.setText(shortNetwork(network));
        setIpRefreshEnabled(FoxholeVpnService.connected);
    }

    private String maskIp(String ip) {
        if (ip.contains(":")) {
            String[] groups = ip.split(":", -1);
            return groups.length >= 2 && !groups[0].isEmpty() && !groups[1].isEmpty()
                ? groups[0] + ":" + groups[1] + ":****" : "****:****";
        }
        String[] octets = ip.split("\\.");
        return octets.length == 4 ? octets[0] + "." + octets[1] + ".**.**" : "********";
    }

    private String shortNetwork(String network) {
        if (network == null || network.isEmpty()) return "—";
        String shortName = network.replaceFirst("(?i)\\s+(corporation|corp\\.?|inc\\.?|limited|ltd\\.?|llc)$", "").trim();
        return shortName.length() > 16 ? shortName.substring(0, 15) + "…" : shortName;
    }

    private void toggleIpVisibility() {
        if (fullExitIp.isEmpty()) return;
        ipRevealed = !ipRevealed;
        ipValue.setText(ipRevealed ? fullExitIp : maskIp(fullExitIp));
        ipValue.setContentDescription(ipRevealed
            ? "IP address visible. Tap to hide." : "IP address hidden. Tap to reveal.");
    }

    private void toggleAppUsage() {
        if (!FoxholeVpnService.connected) return;
        appUsageExpanded = !appUsageExpanded;
        appUsageBody.setVisibility(appUsageExpanded ? View.VISIBLE : View.GONE);
        appUsageChevron.setRotation(appUsageExpanded ? 180 : 0);
        if (appUsageExpanded) loadAppUsage();
    }

    private boolean hasUsageAccess() {
        AppOpsManager appOps = (AppOpsManager) getSystemService(APP_OPS_SERVICE);
        return appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName())
            == AppOpsManager.MODE_ALLOWED;
    }

    private void loadAppUsage() {
        appUsageRows.removeAllViews();
        if (!hasUsageAccess()) {
            TextView note = text("Android requires Usage access to read other apps’ data.", 12);
            note.setTextColor(0xff929b94);
            appUsageRows.addView(note, size(-1, -2));
            TextView openSettings = text("Allow usage access", 13);
            openSettings.setTextColor(0xffa8ed68);
            openSettings.setGravity(Gravity.CENTER);
            openSettings.setBackground(focusBackground(0xff202722, 0xff2a332d, 0xff29352d, 0xffa8ed68, 9));
            openSettings.setFocusable(true);
            openSettings.setOnClickListener(v -> {
                try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
                catch (RuntimeException error) {
                    Toast.makeText(this, "Could not open Usage access settings", Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams actionParams = size(-1, 38);
            actionParams.topMargin = dp(8);
            appUsageRows.addView(openSettings, actionParams);
            return;
        }
        if (appUsageLoading) return;
        long until = System.currentTimeMillis();
        long since = Math.max(0L, until - 24L * 60L * 60L * 1000L);
        appUsageLoading = true;
        appUsageRefreshButton.setEnabled(false);
        appUsageRefreshIcon.setAlpha(0.55f);
        appUsageRefreshAnimation = refreshRotation(appUsageRefreshIcon, appUsageRefreshAnimation, true);
        TextView loading = text("Reading app usage…", 12);
        loading.setTextColor(0xff929b94);
        appUsageRows.addView(loading, size(-1, 34));
        usageWorker.execute(() -> {
            List<AppUsageEntry> entries = null;
            boolean denied = false;
            try { entries = readAppUsage(since, System.currentTimeMillis()); }
            catch (SecurityException error) { denied = true; }
            catch (Exception ignored) {}
            List<AppUsageEntry> result = entries;
            boolean accessDenied = denied;
            runOnUiThread(() -> {
                appUsageLoading = false;
                appUsageRefreshButton.setEnabled(true);
                appUsageRefreshIcon.setAlpha(1f);
                appUsageRefreshAnimation = refreshRotation(appUsageRefreshIcon, appUsageRefreshAnimation, false);
                if (isFinishing() || isDestroyed() || !appUsageExpanded || !FoxholeVpnService.connected) return;
                if (!hasUsageAccess()) {
                    loadAppUsage();
                    return;
                }
                appUsageRows.removeAllViews();
                if (accessDenied) {
                    TextView unavailable = text("Android could not read app usage.", 12);
                    unavailable.setTextColor(0xff929b94);
                    appUsageRows.addView(unavailable, size(-1, 34));
                    return;
                }
                if (result == null || result.isEmpty()) {
                    TextView empty = text("No apps over 1 MB yet.", 12);
                    empty.setTextColor(0xff929b94);
                    appUsageRows.addView(empty, size(-1, 34));
                    return;
                }
                for (AppUsageEntry entry : result) {
                    LinearLayout item = row();
                    item.setPadding(dp(9), 0, dp(9), 0);
                    item.setBackground(shape(0xff202722, 0xff29352d, 10));
                    ImageView appIcon = new ImageView(this);
                    try { appIcon.setImageDrawable(getPackageManager().getApplicationIcon(entry.packageName)); }
                    catch (PackageManager.NameNotFoundException ignored) {
                        appIcon.setImageResource(android.R.drawable.sym_def_app_icon);
                    }
                    appIcon.setContentDescription(entry.name);
                    item.addView(appIcon, size(25, 25));
                    TextView name = text(entry.name, 13);
                    name.setSingleLine(true);
                    name.setEllipsize(TextUtils.TruncateAt.END);
                    name.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, dp(42), 1);
                    nameParams.leftMargin = dp(10);
                    item.addView(name, nameParams);
                    TextView total = text(formatBytes(entry.bytes), 12);
                    total.setTextColor(0xffa8ed68);
                    total.setGravity(Gravity.CENTER_VERTICAL);
                    item.addView(total, size(-2, 42));
                    LinearLayout.LayoutParams itemParams = size(-1, 48);
                    itemParams.bottomMargin = dp(6);
                    appUsageRows.addView(item, itemParams);
                }
            });
        });
    }

    private List<AppUsageEntry> readAppUsage(long since, long until) throws android.os.RemoteException {
        NetworkStatsManager statsManager = getSystemService(NetworkStatsManager.class);
        Map<Integer, Long> totals = new HashMap<>();
        for (int type : new int[]{ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE}) {
            NetworkStats stats = statsManager.querySummary(type, null, since, until);
            if (stats == null) continue;
            try {
                NetworkStats.Bucket bucket = new NetworkStats.Bucket();
                while (stats.hasNextBucket()) {
                    if (!stats.getNextBucket(bucket)) break;
                    int uid = bucket.getUid();
                    if (uid >= 0) totals.merge(uid, bucket.getRxBytes() + bucket.getTxBytes(), Long::sum);
                }
            } finally {
                stats.close();
            }
        }
        LauncherApps launcherApps = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
        Map<Integer, LauncherActivityInfo> apps = new LinkedHashMap<>();
        UserHandle user = Process.myUserHandle();
        for (LauncherActivityInfo activity : launcherApps.getActivityList(null, user)) {
            ApplicationInfo app = activity.getApplicationInfo();
            if (!app.packageName.equals(getPackageName())) apps.putIfAbsent(app.uid, activity);
        }
        List<AppUsageEntry> result = new ArrayList<>();
        for (Map.Entry<Integer, LauncherActivityInfo> app : apps.entrySet()) {
            ApplicationInfo info = app.getValue().getApplicationInfo();
            long bytes = totals.getOrDefault(app.getKey(), 0L);
            if (bytes > 1024L * 1024) {
                result.add(new AppUsageEntry(app.getValue().getLabel().toString(), info.packageName, bytes));
            }
        }
        result.sort((a, b) -> {
            int byUsage = Long.compare(b.bytes, a.bytes);
            return byUsage != 0 ? byUsage : a.name.compareToIgnoreCase(b.name);
        });
        return result;
    }

    private void updateTraffic(long downloaded, long uploaded, long downloadRate, long uploadRate) {
        downloadRateValue.setText(formatBytes(downloadRate) + "/s");
        uploadRateValue.setText(formatBytes(uploadRate) + "/s");
        downloadTotalValue.setText(formatBytes(downloaded) + " total");
        uploadTotalValue.setText(formatBytes(uploaded) + " total");
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return Math.max(0, bytes) + " B";
        String[] units = {"KB", "MB", "GB", "TB"};
        double value = bytes;
        int unit = -1;
        do { value /= 1024; unit++; } while (value >= 1024 && unit < units.length - 1);
        return String.format(Locale.US, "%.1f %s", value, units[unit]);
    }

    private void refreshIp() {
        if (!FoxholeVpnService.connected || !ipRefreshButton.isEnabled()) return;
        setIpRefreshEnabled(false);
        ipRefreshIcon.setAlpha(1f);
        ipRefreshAnimation = refreshRotation(ipRefreshIcon, ipRefreshAnimation, true);
        worker.execute(() -> {
            String response = null;
            try { response = NativeCore.refreshIp(); } catch (Throwable ignored) {}
            String result = response;
            runOnUiThread(() -> {
                ipRefreshAnimation = refreshRotation(ipRefreshIcon, ipRefreshAnimation, false);
                setIpRefreshEnabled(FoxholeVpnService.connected);
                if (isFinishing() || isDestroyed()) return;
                try {
                    if (result == null || result.startsWith("ERR:")) throw new Exception();
                    JSONObject info = new JSONObject(result);
                    FoxholeVpnService.activeIp = info.optString("ip", "");
                    FoxholeVpnService.activePlace = info.optString("place", "");
                    FoxholeVpnService.activeNetwork = info.optString("network", "");
                    updateIp(FoxholeVpnService.activeIp, FoxholeVpnService.activePlace, FoxholeVpnService.activeNetwork);
                } catch (Exception error) {
                    Toast.makeText(this, "Could not refresh exit IP", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private TextView text(String label, int size) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextColor(Color.WHITE);
        view.setTextSize(size);
        return view;
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private void updateAccount() {
        JSONObject account = AccountVault.load(this);
        String email = account == null ? null : account.optString("email", "");
        if (email == null || email.isEmpty()) {
            accountButton.setContentDescription("Sign in to Mozilla account");
            accountButton.setTooltipText("Sign in");
        } else {
            accountButton.setContentDescription("Mozilla account, signed in");
            accountButton.setTooltipText("Mozilla account");
        }
    }

    private void accountAction() {
        JSONObject account = AccountVault.load(this);
        if (account == null || account.optString("email", "").isEmpty()) {
            startActivityForResult(new Intent(this, SignInActivity.class), SIGN_IN_REQUEST);
        } else {
            String email = account.optString("email", "Mozilla account");
            new android.app.AlertDialog.Builder(this)
                .setTitle("Mozilla account")
                .setMessage(email)
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Sign in on a TV", (dialog, which) ->
                    startActivity(new Intent(MainActivity.this, TvPairScanActivity.class)))
                .setPositiveButton("Sign out", (dialog, which) -> {
                    AccountVault.clear(this);
                    updateAccount();
                    if (FoxholeVpnService.connected || FoxholeVpnService.starting) {
                        startService(new Intent(this, FoxholeVpnService.class).setAction(FoxholeVpnService.ACTION_DISCONNECT));
                    }
                })
                .show();
        }
    }

    private void onConnect() {
        if (FoxholeVpnService.disconnecting || "Disconnecting".equals(connectionState)) return;
        if (FoxholeVpnService.connected || FoxholeVpnService.starting || "Connecting".equals(connectionState)) {
            startService(new Intent(this, FoxholeVpnService.class).setAction(FoxholeVpnService.ACTION_DISCONNECT));
            setConnectionHeader("Disconnecting", null, false);
            syncLocationSelection();
            return;
        }
        if (AccountVault.load(this) == null) {
            pendingConnect = true;
            startActivityForResult(new Intent(this, SignInActivity.class), SIGN_IN_REQUEST);
            return;
        }
        requestVpnPermission();
    }

    private void requestVpnPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !notificationPrompted &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notificationPrompted = true;
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
            return;
        }
        Intent consent = VpnService.prepare(this);
        if (consent != null) startActivityForResult(consent, VPN_REQUEST);
        else startVpn();
    }

    private void startVpn() {
        Intent intent = new Intent(this, FoxholeVpnService.class)
            .setAction(FoxholeVpnService.ACTION_CONNECT)
            .putExtra(FoxholeVpnService.EXTRA_COUNTRY, selected == null ? "fastest" : selected);
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
        setConnectionHeader("Connecting", null, false);
        syncLocationSelection();
    }

    @Override protected void onResume() {
        super.onResume();
        syncVpnState();
        updateAccount();
        resumed = true;
        resumePendingUpdate();
        if (appUsageExpanded && FoxholeVpnService.connected && !appUsageLoading) loadAppUsage();
        if (pendingConnect && AccountVault.load(this) != null) {
            pendingConnect = false;
            requestVpnPermission();
        }
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onStart() {
        super.onStart();
        if (!receiverRegistered) {
            IntentFilter filter = new IntentFilter(FoxholeVpnService.ACTION_STATE);
            androidx.core.content.ContextCompat.registerReceiver(this, vpnReceiver, filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
            receiverRegistered = true;
        }
    }

    @Override protected void onStop() {
        if (receiverRegistered) {
            unregisterReceiver(vpnReceiver);
            receiverRegistered = false;
        }
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        outState.putBoolean(STATE_PENDING_CONNECT, pendingConnect);
        super.onSaveInstanceState(outState);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SIGN_IN_REQUEST) {
            updateAccount();
            boolean connectAfterSignIn = resultCode == RESULT_OK && pendingConnect;
            pendingConnect = false;
            if (connectAfterSignIn) requestVpnPermission();
        } else if (requestCode == VPN_REQUEST) {
            if (resultCode == RESULT_OK) startVpn();
            else {
                setConnectionHeader("Disconnected", null, false);
                syncLocationSelection();
                Toast.makeText(this, "Android VPN permission is required to connect", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == NOTIFICATION_REQUEST) requestVpnPermission();
    }

    private void render() {
        list.removeAllViews();
        addRow(null);
        for (Region region : regions) addRow(region);
        syncLocationSelection();
    }

    private boolean canSelectLocation() {
        return !FoxholeVpnService.connected && !FoxholeVpnService.starting
            && !"Connecting".equals(connectionState) && !"Disconnecting".equals(connectionState);
    }

    private void syncLocationSelection() {
        boolean enabled = canSelectLocation();
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if ("location-row".equals(child.getTag())) {
                child.setEnabled(enabled);
                child.setFocusable(enabled);
                child.setAlpha(enabled ? 1f : 0.55f);
            }
        }
    }

    private void addRow(Region region) {
        LinearLayout item = row();
        item.setPadding(dp(14), dp(10), dp(14), dp(10));
        boolean active = region == null ? selected == null : region.code.equals(selected);
        item.setBackground(focusBackground(active ? 0xff202722 : 0xff191d1a,
            active ? 0xff202722 : 0xff191d1a, 0xff29352d, 0xffa8ed68, 10));
        item.setFocusable(true);
        item.setTag("location-row");
        item.setContentDescription(region == null ? "Fastest" : region.name);
        if (region == null) {
            TextView symbol = text("◎", 26); symbol.setGravity(Gravity.CENTER);
            symbol.setTextColor(0xffa8ed68); item.addView(symbol, size(32, 32));
        } else {
            ImageView flag = new ImageView(this);
            try (java.io.InputStream in = getAssets().open("flags/" + region.code.toLowerCase(java.util.Locale.ROOT) + "@2x.png")) {
                flag.setImageDrawable(android.graphics.drawable.Drawable.createFromStream(in, null));
            } catch (java.io.IOException ignored) { flag.setImageResource(android.R.drawable.ic_menu_mylocation); }
            flag.setContentDescription(region.code);
            item.addView(flag, size(32, 32));
        }
        TextView name = text(region == null ? "Fastest" : region.name, 15);
        if (region != null && region.paid) {
            SpannableString label = new SpannableString(region.name + " $");
            int marker = label.length() - 1;
            label.setSpan(new RelativeSizeSpan(0.6f), marker, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            label.setSpan(new ForegroundColorSpan(0xff929b94), marker, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            name.setText(label);
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(36), 1);
        p.leftMargin = dp(12); name.setGravity(Gravity.CENTER_VERTICAL);
        item.addView(name, p);
        long latency = region == null ? regions.stream().filter(r -> r.pingMillis >= 0)
            .mapToLong(r -> r.pingMillis).min().orElse(-1) : region.pingMillis;
        if (pinging) {
            TextView ping = text("···", 18);
            ping.setTextColor(0xffa8ed68);
            ping.setContentDescription("Pinging location");
            ping.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams pingParams = size(34, 32);
            pingParams.leftMargin = dp(8);
            item.addView(ping, pingParams);
        } else if (latency >= 0) {
            TextView ping = text(latency + " ms", 12);
            ping.setTextColor(0xffa8ed68);
            LinearLayout.LayoutParams pingParams = size(-2, 32);
            pingParams.leftMargin = dp(8);
            ping.setGravity(Gravity.CENTER_VERTICAL);
            item.addView(ping, pingParams);
        }
        item.setOnClickListener(v -> {
            if (!canSelectLocation()) return;
            selected = region == null ? null : region.code;
            render();
        });
        list.addView(item, size(-1, -2));
        View line = new View(this); line.setBackgroundColor(0xff2a332d); list.addView(line, size(-1, 1));
    }

    private static List<Region> decodeRegions(String response) {
        List<Region> found = new ArrayList<>();
        if (response == null || response.startsWith("ERR:")) return found;
        try {
            JSONArray records = new JSONArray(response);
            HashSet<String> seen = new HashSet<>();
            for (int i = 0; i < records.length(); i++) {
                JSONObject item = records.optJSONObject(i);
                if (item == null) continue;
                String code = item.optString("code");
                if (code.matches("[A-Za-z]{2}") && seen.add(code)) {
                    found.add(new Region(code, item.optString("name", code), item.optBoolean("locked")));
                }
            }
        } catch (org.json.JSONException ignored) {}
        Collections.sort(found, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return found;
    }

    private void cancelRegionRefresh() {
        NativeCore.cancelRegionRefresh(regionRefreshId);
        regionRefreshId = 0;
        busy = false;
        setLocationsLoading(false);
    }

    private void load(boolean manual) {
        if (busy) return;
        long request = NEXT_REGION_REFRESH.incrementAndGet();
        regionRefreshId = request;
        NativeCore.beginRegionRefresh(request);
        busy = true;
        setLocationsLoading(true);
        worker.execute(() -> {
            List<Region> found = decodeRegions(NativeCore.regions(request));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || request != regionRefreshId) return;
                NativeCore.cancelRegionRefresh(request);
                regionRefreshId = 0;
                busy = false;
                setLocationsLoading(false);
                if (!found.isEmpty()) {
                    regions.clear();
                    regions.addAll(found);
                    render();
                } else if (manual || regions.isEmpty()) {
                    String message = regions.isEmpty() ? "Could not load VPN locations"
                        : "Refresh failed. Using saved VPN locations.";
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void pingLocations() {
        if (pinging || regions.isEmpty()) return;
        pinging = true;
        render();
        worker.execute(() -> {
            String response = null;
            try { response = NativeCore.pingLocations(); }
            catch (Throwable ignored) {}
            HashMap<String, Long> latency = new HashMap<>();
            try {
                if (response != null) {
                    JSONArray ranked = new JSONArray(response);
                    for (int i = 0; i < ranked.length(); i++) {
                        JSONObject result = ranked.optJSONObject(i);
                        if (result != null) latency.put(result.optString("code"), result.optLong("ping", -1));
                    }
                }
            } catch (Exception ignored) {}
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (latency.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Could not ping locations", Toast.LENGTH_SHORT).show();
                } else {
                    for (Region region : regions) region.pingMillis = latency.getOrDefault(region.code, -1L);
                    Collections.sort(regions, (a, b) -> {
                        if (a.pingMillis < 0) return b.pingMillis < 0 ? a.name.compareToIgnoreCase(b.name) : 1;
                        if (b.pingMillis < 0) return -1;
                        int byPing = Long.compare(a.pingMillis, b.pingMillis);
                        return byPing != 0 ? byPing : a.name.compareToIgnoreCase(b.name);
                    });
                }
                pinging = false;
                render();
            });
        });
    }

    @Override protected void onDestroy() {
        if (connectPulse != null) connectPulse.cancel();
        if (locationsRefreshAnimation != null) locationsRefreshAnimation.cancel();
        if (ipRefreshAnimation != null) ipRefreshAnimation.cancel();
        if (activeDownload != null) activeDownload.cancel();
        NativeCore.cancelRegionRefresh(regionRefreshId);
        activeDownload = null;
        updateWorker.shutdownNow();
        worker.shutdownNow();
        usageWorker.shutdownNow();
        super.onDestroy();
    }
}
