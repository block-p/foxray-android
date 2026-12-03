package org.foxholers.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.browser.customtabs.CustomTabsIntent;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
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
    private boolean exchanging;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xff101311);
        getWindow().setNavigationBarColor(0xff101311);
        buildScreen();

        Intent intent = getIntent();
        if (intent != null && intent.getData() != null) {
            handleCallback(intent.getData());
        } else if (AccountVault.load(getApplicationContext()) != null) {
            setResult(RESULT_OK);
            finish();
        } else {
            beginLogin();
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
        message = text("Opening secure sign-in in your browser…", 14);
        message.setTextColor(0xffaeb8b0);
        LinearLayout.LayoutParams messageParams = size(-1, -2);
        messageParams.topMargin = dp(12);
        root.addView(message, messageParams);

        TextView open = text("Open sign-in", 15);
        open.setGravity(Gravity.CENTER);
        open.setTypeface(null, Typeface.BOLD);
        open.setTextColor(0xff101311);
        open.setBackground(shape(0xffa8ed68, 0xffa8ed68, 14));
        LinearLayout.LayoutParams openParams = size(-1, 52);
        openParams.topMargin = dp(22);
        root.addView(open, openParams);
        open.setOnClickListener(v -> beginLogin());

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

            String version = BuildConfig.VERSION_NAME;
            Uri.Builder builder = Uri.parse("https://vpn.mozilla.org/api/v2/vpn/login/android").buildUpon()
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("user_agent", "MozillaVPN/" + version + " (Android)")
                .appendQueryParameter("utm_medium", "vpn-client")
                .appendQueryParameter("utm_source", "android-customtab-flow");
            Uri authUri = builder.build();
            try {
                new CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this, authUri);
            } catch (Exception customTabError) {
                Intent browser = new Intent(Intent.ACTION_VIEW, authUri);
                if (browser.resolveActivity(getPackageManager()) == null) throw customTabError;
                startActivity(browser);
            }
            message.setText("Sign in with Mozilla in the browser. Foxray will return here when you finish.");
        } catch (Exception error) {
            AccountVault.clearPendingLogin(this);
            message.setText("Could not open the secure Mozilla sign-in. Check that a browser is installed.");
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        Uri data = intent == null ? null : intent.getData();
        if (data != null) handleCallback(data);
    }

    private void handleCallback(Uri callback) {
        if (!CALLBACK_SCHEME.equals(callback.getScheme())
                || !"login".equals(callback.getHost())
                || !"/success".equals(callback.getPath())) return;
        String code = callback.getQueryParameter("code");
        JSONObject pending = AccountVault.loadPendingLogin(getApplicationContext());
        if (code == null || !code.matches("[A-Za-z0-9._~-]{8,4096}") || pending == null
                || pending.optLong("expiresAt", 0) < System.currentTimeMillis()) {
            AccountVault.clearPendingLogin(this);
            message.setText("Mozilla sign-in expired or returned an invalid response. Please try again.");
            return;
        }
        if (exchanging) return;
        exchanging = true;
        message.setText("Finishing Mozilla sign-in…");
        String verifier = pending.optString("verifier", "");
        worker.execute(() -> exchangeCode(code, verifier));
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
            AccountVault.save(getApplicationContext(), account);
            AccountVault.clearPendingLogin(getApplicationContext());
            main.post(() -> {
                setResult(RESULT_OK);
                finish();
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
        worker.shutdownNow();
        super.onDestroy();
    }
}
