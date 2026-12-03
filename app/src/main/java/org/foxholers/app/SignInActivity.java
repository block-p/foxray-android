package org.foxholers.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.browser.customtabs.CustomTabsIntent;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** Mozilla's supported browser-based PKCE login, matching Mozilla VPN for Android. */
public final class SignInActivity extends Activity {
    private static final String API = "https://vpn.mozilla.org/api/v2/vpn/login/verify";
    private static final String CALLBACK_SCHEME = "mozilla-vpn";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView message;
    private ImageView qrImage;
    private boolean exchanging;
    private boolean tvMode;
    private boolean tvPairMode;
    private TvPairingServer pairingServer;
    private String tvVerifier;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xff101311);
        getWindow().setNavigationBarColor(0xff101311);
        tvMode = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_TYPE_MASK)
            == Configuration.UI_MODE_TYPE_TELEVISION;
        buildScreen();

        Intent intent = getIntent();
        if (intent != null && intent.getData() != null) {
            handleCallback(intent.getData());
        } else if (AccountVault.load(getApplicationContext()) != null) {
            setResult(RESULT_OK);
            finish();
        } else {
            if (tvMode) beginTvPairing();
        }
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setBackgroundColor(0xff101311);
        root.setPadding(dp(24), dp(20), dp(24), dp(20));

        TextView title = text("Mozilla account", 22);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title, size(-1, -2));
        message = text(tvMode
            ? "Scan this code in Foxray on your phone. Both devices must use the same Wi-Fi."
            : "Sign in securely with Mozilla in your browser, or scan a TV sign-in code.", 14);
        message.setTextColor(0xffaeb8b0);
        LinearLayout.LayoutParams messageParams = size(-1, -2);
        messageParams.topMargin = dp(12);
        root.addView(message, messageParams);

        if (tvMode) {
            qrImage = new ImageView(this);
            qrImage.setAdjustViewBounds(true);
            qrImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
            qrImage.setBackground(shape(Color.WHITE, 0xff2a332d, 12));
            LinearLayout.LayoutParams qrParams = size(270, 270);
            qrParams.gravity = Gravity.CENTER_HORIZONTAL;
            qrParams.topMargin = dp(18);
            root.addView(qrImage, qrParams);
        }

        TextView open = text(tvMode ? "Sign in on this TV" : "Sign in on this device", 15);
        open.setGravity(Gravity.CENTER);
        open.setTypeface(null, Typeface.BOLD);
        open.setTextColor(0xff101311);
        open.setBackground(shape(0xffa8ed68, 0xffa8ed68, 14));
        LinearLayout.LayoutParams openParams = size(-1, 52);
        openParams.topMargin = dp(22);
        root.addView(open, openParams);
        open.setOnClickListener(v -> beginLogin());

        if (!tvMode) {
            TextView scan = text("Scan a Foxray TV QR code", 15);
            scan.setGravity(Gravity.CENTER);
            scan.setTypeface(null, Typeface.BOLD);
            scan.setTextColor(0xffa8ed68);
            scan.setBackground(shape(0xff202722, 0xff2a332d, 14));
            LinearLayout.LayoutParams scanParams = size(-1, 52);
            scanParams.topMargin = dp(10);
            root.addView(scan, scanParams);
            scan.setOnClickListener(v -> startActivity(new Intent(this, TvPairScanActivity.class)));
        }

        TextView close = text("Cancel", 14);
        close.setGravity(Gravity.CENTER);
        close.setTextColor(0xffaeb8b0);
        LinearLayout.LayoutParams closeParams = size(-1, 48);
        closeParams.topMargin = dp(4);
        root.addView(close, closeParams);
        close.setOnClickListener(v -> { AccountVault.clearPendingLogin(this); finish(); });
        SafeContent.set(this, root);
    }

    private void beginLogin() {
        if (isFinishing() || exchanging) return;
        try {
            tvPairMode = false;
            closePairingServer();
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            String verifier = android.util.Base64.encodeToString(random,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            Arrays.fill(random, (byte) 0);
            String challenge = android.util.Base64.encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)),
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            AccountVault.savePendingLogin(getApplicationContext(), verifier,
                System.currentTimeMillis() + 10 * 60 * 1000L);

            Uri.Builder builder = Uri.parse("https://vpn.mozilla.org/api/v2/vpn/login/android").buildUpon()
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("user_agent", "MozillaVPN/Android")
                .appendQueryParameter("utm_medium", "vpn-client")
                .appendQueryParameter("utm_source", "android-customtab-flow");
            Uri authUri = builder.build();
            // Use the full system browser for account sign-in, then return through
            // the registered Mozilla callback deep link.
            Intent browser = new Intent(Intent.ACTION_VIEW, authUri);
            if (browser.resolveActivity(getPackageManager()) == null) {
                throw new IllegalStateException("No browser can open Mozilla sign-in.");
            }
            startActivity(browser);
            message.setText("Sign in with Mozilla in the browser. Foxray will return here when you finish.");
        } catch (Exception error) {
            AccountVault.clearPendingLogin(this);
            message.setText("Could not open the secure Mozilla sign-in. Check that a browser is installed.");
        }
    }

    private void beginTvPairing() {
        if (!tvMode || isFinishing() || exchanging) return;
        closePairingServer();
        try {
            tvPairMode = true;
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            tvVerifier = android.util.Base64.encodeToString(random,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            Arrays.fill(random, (byte) 0);
            String challenge = android.util.Base64.encodeToString(
                MessageDigest.getInstance("SHA-256").digest(tvVerifier.getBytes(StandardCharsets.US_ASCII)),
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            long expiresAt = System.currentTimeMillis() + 5 * 60 * 1000L;
            AccountVault.savePendingLogin(getApplicationContext(), tvVerifier, expiresAt);

            Uri authUri = Uri.parse("https://vpn.mozilla.org/api/v2/vpn/login/android").buildUpon()
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("user_agent", "MozillaVPN/AndroidTV")
                .appendQueryParameter("utm_medium", "vpn-client")
                .appendQueryParameter("utm_source", "android-tv-qr-flow")
                .build();

            pairingServer = TvPairingServer.start(this, new TvPairingServer.Listener() {
                @Override public void onCode(String code) {
                    main.post(() -> {
                        if (isFinishing() || tvVerifier == null) return;
                        exchanging = true;
                        message.setText("Finishing Mozilla sign-in from your phone…");
                        worker.execute(() -> exchangeCode(code, tvVerifier));
                    });
                }
                @Override public void onError(String error) {
                    main.post(() -> {
                        if (!isFinishing()) message.setText(error);
                    });
                }
            });
            String qrText = pairingServer.qrPayload(authUri.toString());
            EnumMap<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 2);
            com.google.zxing.common.BitMatrix matrix = new MultiFormatWriter()
                .encode(qrText, BarcodeFormat.QR_CODE, 600, 600, hints);
            int[] pixels = new int[matrix.getWidth() * matrix.getHeight()];
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    pixels[y * matrix.getWidth() + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bitmap = Bitmap.createBitmap(matrix.getWidth(), matrix.getHeight(), Bitmap.Config.RGB_565);
            bitmap.setPixels(pixels, 0, matrix.getWidth(), 0, 0, matrix.getWidth(), matrix.getHeight());
            qrImage.setImageBitmap(bitmap);
            qrImage.setOnClickListener(v -> beginTvPairing());
            message.setText("Open Foxray on your phone, scan this QR, and finish Google sign-in in its browser. The QR expires in 5 minutes.");
        } catch (Exception error) {
            closePairingServer();
            message.setText(error instanceof IllegalStateException ? error.getMessage()
                : "Could not create TV sign-in. Connect the TV and phone to the same Wi-Fi and try again.");
        }
    }

    private void closePairingServer() {
        if (pairingServer != null) {
            pairingServer.close();
            pairingServer = null;
        }
        tvVerifier = null;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        Uri data = intent == null ? null : intent.getData();
        if (data != null) handleCallback(data);
    }

    private void handleCallback(Uri callback) {
        if (!CALLBACK_SCHEME.equals(callback.getScheme())) return;
        String code = callback.getQueryParameter("code");
        JSONObject pending = AccountVault.loadPendingLogin(getApplicationContext());
        if (code == null && callback.getQueryParameter("error") != null) {
            AccountVault.clearPendingLogin(this);
            message.setText("Mozilla sign-in was cancelled or rejected. Tap sign in to try again.");
            return;
        }
        if (code == null || !code.matches("[A-Za-z0-9._~-]{8,4096}")
                || pending == null || pending.optLong("expiresAt", 0) < System.currentTimeMillis()) {
            if (pending != null && pending.optLong("expiresAt", 0) < System.currentTimeMillis()) {
                AccountVault.clearPendingLogin(this);
            }
            message.setText("Mozilla sign-in expired or returned an invalid response. Please try again.");
            return;
        }
        if (exchanging) return;
        exchanging = true;
        if ("tv_handoff".equals(pending.optString("mode"))) {
            message.setText("Sending the one-time sign-in code to your TV…");
            worker.execute(() -> forwardCodeToTv(code, pending));
        } else {
            message.setText("Finishing Mozilla sign-in…");
            String verifier = pending.optString("verifier", "");
            worker.execute(() -> exchangeCode(code, verifier));
        }
    }

    private void forwardCodeToTv(String code, JSONObject pending) {
        Socket socket = null;
        try {
            Uri callback = Uri.parse(pending.optString("callbackUrl", ""));
            String pairSecret = pending.optString("pairSecret", "");
            if (!"http".equals(callback.getScheme()) || !"/complete".equals(callback.getPath())
                    || callback.getHost() == null || callback.getPort() < 1024
                    || !pairSecret.matches("[A-Za-z0-9_-]{40,50}")
                    || pending.optLong("expiresAt", 0) < System.currentTimeMillis()) {
                throw new IllegalStateException("The TV pairing session expired. Scan a new QR code.");
            }
            JSONObject payload = new JSONObject();
            payload.put("code", code);
            payload.put("pairSecret", pairSecret);
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            socket = new Socket();
            socket.connect(new java.net.InetSocketAddress(callback.getHost(), callback.getPort()), 5000);
            socket.setSoTimeout(7000);
            OutputStream output = socket.getOutputStream();
            output.write(("POST /complete HTTP/1.1\r\nHost: " + callback.getHost()
                + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            output.write(body);
            output.flush();
            Arrays.fill(body, (byte) 0);
            byte[] response = new byte[2048];
            int count = socket.getInputStream().read(response);
            String firstLine = count <= 0 ? "" : new String(response, 0, count, StandardCharsets.US_ASCII);
            Arrays.fill(response, (byte) 0);
            if (!firstLine.startsWith("HTTP/1.1 200 ")) {
                throw new IllegalStateException("The TV did not accept the sign-in code. Create a new QR code.");
            }
            AccountVault.clearPendingLogin(getApplicationContext());
            main.post(() -> {
                Toast.makeText(this, "Sign-in code sent. Finish setup on your TV.", Toast.LENGTH_LONG).show();
                setResult(RESULT_CANCELED);
                finish();
            });
        } catch (Exception error) {
            AccountVault.clearPendingLogin(getApplicationContext());
            String reason = error instanceof IllegalStateException ? error.getMessage()
                : "Could not reach the TV. Put both devices on the same Wi-Fi and scan a fresh QR.";
            main.post(() -> {
                exchanging = false;
                if (!isFinishing()) message.setText(reason);
            });
        } finally {
            if (socket != null) try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private void exchangeCode(String code, String verifier) {
        HttpURLConnection connection = null;
        try {
            JSONObject payload = new JSONObject();
            payload.put("code", code);
            payload.put("code_verifier", verifier);
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            connection = (HttpURLConnection) new URL(API).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(body); }
            Arrays.fill(body, (byte) 0);
            int status = connection.getResponseCode();
            InputStream input = status >= 200 && status < 300
                ? connection.getInputStream() : connection.getErrorStream();
            String response = readBounded(input, 256 * 1024);
            if (status < 200 || status >= 300) throw new IllegalStateException("Mozilla sign-in was rejected (HTTP " + status + ").");
            JSONObject result = new JSONObject(response);
            JSONObject user = result.optJSONObject("user");
            String token = result.optString("token", "");
            String email = user == null ? "" : user.optString("email", "");
            if (!validToken(token) || !email.contains("@") || email.length() > 320 || hasControls(email)) {
                throw new IllegalStateException("Mozilla returned an incomplete sign-in response.");
            }
            JSONObject account = new JSONObject();
            account.put("email", email);
            // Mark this as the VPN API bearer token so native code can
            // distinguish it from legacy 64-character FxA session tokens.
            account.put("authToken", "vpnBearer:" + token);
            account.put("verified", true);
            main.post(() -> {
                if (tvPairMode) {
                    new android.app.AlertDialog.Builder(this)
                        .setTitle("Confirm Mozilla account")
                        .setMessage("Continue on this TV as " + email + "?")
                        .setNegativeButton("Cancel", (dialog, which) -> {
                            AccountVault.clearPendingLogin(this);
                            message.setText("Sign-in cancelled. Scan a new QR code to try again.");
                        })
                        .setPositiveButton("Continue", (dialog, which) -> saveAuthenticatedAccount(account))
                        .setCancelable(false)
                        .show();
                } else {
                    saveAuthenticatedAccount(account);
                }
            });
        } catch (Exception error) {
            AccountVault.clearPendingLogin(getApplicationContext());
            String reason = error instanceof IllegalStateException ? error.getMessage()
                : "Could not finish Mozilla sign-in. Check your connection and try again.";
            main.post(() -> {
                exchanging = false;
                if (!isFinishing()) message.setText(reason);
            });
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void saveAuthenticatedAccount(JSONObject account) {
        try {
            AccountVault.save(getApplicationContext(), account);
            AccountVault.clearPendingLogin(getApplicationContext());
            setResult(RESULT_OK);
            finish();
        } catch (Exception error) {
            message.setText("Foxray could not securely save this account.");
        }
    }

    private static String readBounded(InputStream input, int limit) throws Exception {
        if (input == null) throw new IllegalStateException("Mozilla returned an empty response.");
        try (InputStream source = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = source.read(buffer)) != -1) {
                if (output.size() + count > limit) throw new IllegalStateException("Mozilla returned an oversized response.");
                output.write(buffer, 0, count);
            }
            Arrays.fill(buffer, (byte) 0);
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static boolean validToken(String token) {
        if (token.length() < 32 || token.length() > 8192) return false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (!(Character.isLetterOrDigit(c) || "._~+/-=".indexOf(c) >= 0)) return false;
        }
        return true;
    }

    private static boolean hasControls(String value) {
        for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) return true;
        return false;
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.WHITE);
        view.setTextSize(size);
        return view;
    }

    private GradientDrawable shape(int color, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private LinearLayout.LayoutParams size(int width, int height) {
        return new LinearLayout.LayoutParams(width < 0 ? width : dp(width), height < 0 ? height : dp(height));
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    @Override public void onBackPressed() {
        AccountVault.clearPendingLogin(this);
        finish();
    }

    @Override protected void onDestroy() {
        closePairingServer();
        worker.shutdownNow();
        super.onDestroy();
    }
}
