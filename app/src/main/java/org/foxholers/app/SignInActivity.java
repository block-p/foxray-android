package org.foxholers.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

public final class SignInActivity extends Activity {
    /** Allows starting a fresh Mozilla login even when a bucket account is already stored. */
    static final String EXTRA_FORCE_LOGIN = "force_login";
    private static final String CHANNEL_SCRIPT =
        "(function(){if(location.hostname!=='accounts.firefox.com'||window.foxholeChannel)return;" +
        "window.foxholeChannel=true;" +
        "const post=m=>window.FoxholeBridge.postMessage(__FOXHOLE_BRIDGE_NONCE__,JSON.stringify(m));" +
        "const reply=(command,messageId,data)=>window.dispatchEvent(new CustomEvent('WebChannelMessageToContent'," +
        "{detail:{id:'account_updates',message:{command,messageId,data}}}));" +
        "window.addEventListener('WebChannelMessageToChrome',e=>{let d;" +
        "try{d=typeof e.detail==='string'?JSON.parse(e.detail):e.detail}catch{return}" +
        "if(!d||d.id!=='account_updates'||!d.message)return;" +
        "const {command,messageId,data}=d.message;" +
        "if(command==='fxaccounts:fxa_status')reply(command,messageId,{clientId:'5882386c6d801776'," +
        "capabilities:{engines:[],multiService:true,pairing:false,choose_what_to_sync:false," +
        "keys_optional:true,can_link_account_uid:true}});" +
        "else if(command==='fxaccounts:can_link_account')reply(command,messageId,{ok:true});" +
        "else if(command==='fxaccounts:oauth_flow_is_active')reply(command,messageId,{isActive:true});" +
        "else if(command==='fxaccounts:login'&&data&&data.sessionToken)post({t:'login',account:" +
        "{email:data.email,sessionToken:data.sessionToken,uid:data.uid,verified:!!data.verified}});" +
        "else if(command==='fxaccounts:oauth_login')post({t:'done'});" +
        "});" +
        "document.addEventListener('submit',e=>{" +
        "if(e.isTrusted&&e.target instanceof HTMLFormElement&&" +
        "e.target.querySelector('input[autocomplete=one-time-code],input[name=code][inputmode]'))" +
        "post({t:'verifying'});},true);" +
        "document.addEventListener('paste',e=>{" +
        "if(e.isTrusted&&e.target instanceof HTMLInputElement&&e.target.autocomplete==='one-time-code')" +
        "post({t:'verifying'});},true);})();true;";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String bridgeNonce = newBridgeNonce();
    private TextView message;
    private WebView web;
    private FrameLayout verificationOverlay;
    private String sessionToken;
    private String email;
    private String uid;
    private long verifyUntil;
    private boolean checking;
    private boolean confirmed;
    private boolean finished;
    private final Runnable checkSessionAgain = this::checkSession;
    private final Runnable showVerificationPage = () -> {
        if (finished || isFinishing()) return;
        hideVerificationOverlay();
        message.setText("Continue verification on the Mozilla page if prompted.");
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent launchIntent = getIntent();
        boolean forceLogin = launchIntent != null && launchIntent.getBooleanExtra(EXTRA_FORCE_LOGIN, false);
        if (!forceLogin && AccountVault.load(getApplicationContext()) != null) {
            setResult(RESULT_OK);
            finish();
            return;
        }
        Ui.theme(this);

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout header = Ui.row(this);
        header.setPadding(dp(20), dp(8), dp(20), dp(8));
        header.setBackgroundColor(Ui.BG);
        LinearLayout titles = Ui.column(this);
        TextView title = Ui.text(this, "Mozilla account", 20, Ui.sansBold(this), Ui.TEXT);
        title.setLetterSpacing(-0.01f);
        titles.addView(title);
        TextView subtitle = Ui.text(this, "Sign in with your own Mozilla account", 12, Ui.sans(this), Ui.TEXT_3);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView close = new ImageView(this);
        close.setImageResource(R.drawable.ic_close);
        close.setColorFilter(Ui.TEXT_2);
        close.setPadding(dp(14), dp(14), dp(14), dp(14));
        close.setBackground(Ui.focusBackground(this, Ui.SURFACE, Ui.BORDER, Ui.SURFACE_2, Ui.ACCENT, 8));
        close.setFocusable(true);
        close.setClickable(true);
        close.setContentDescription("Close sign in");
        close.setTooltipText("Close");
        close.setOnClickListener(v -> finish());
        header.addView(close, size(48, 48));
        root.addView(header);

        message = Ui.text(this, "Loading Mozilla sign-in…", 13, Ui.sans(this), Ui.TEXT_2);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams messageParams = new LinearLayout.LayoutParams(-1, -2);
        messageParams.setMargins(dp(20), dp(2), dp(20), dp(10));
        root.addView(message, messageParams);

        web = new WebView(this);
        web.setBackgroundColor(Color.WHITE);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setSupportMultipleWindows(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setUserAgentString(browserUserAgent());
        web.addJavascriptInterface(new MozillaBridge(), "FoxholeBridge");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                WebView temp = new WebView(view.getContext());
                temp.setWebViewClient(new WebViewClient() {
                    @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                        Uri u = req.getUrl();
                        if ("https".equals(u.getScheme())) view.loadUrl(u.toString());
                        return true;
                    }
                });
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("https".equals(uri.getScheme()) && uri.getUserInfo() == null) return false;
                return true;
            }
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                if (accountsOrigin(Uri.parse(url))) view.evaluateJavascript(channelScript(), null);
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (accountsOrigin(Uri.parse(url))) view.evaluateJavascript(channelScript(), null);
            }
        });
        LinearLayout browserFrame = new LinearLayout(this);
        browserFrame.setOrientation(LinearLayout.VERTICAL);
        browserFrame.setPadding(dp(1), dp(1), dp(1), dp(1));
        browserFrame.setBackground(Ui.shape(this, Ui.SURFACE, Ui.BORDER, 8));
        FrameLayout browser = new FrameLayout(this);
        browser.setBackground(Ui.shape(this, Ui.SURFACE, Color.TRANSPARENT, 7));
        browser.setClipToOutline(true);
        browser.addView(web, new FrameLayout.LayoutParams(-1, -1));
        verificationOverlay = new FrameLayout(this);
        verificationOverlay.setBackgroundColor(Ui.BG);
        verificationOverlay.setClickable(true);
        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminateTintList(ColorStateList.valueOf(Ui.ACCENT));
        verificationOverlay.addView(progress,
            new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
        verificationOverlay.setVisibility(View.GONE);
        browser.addView(verificationOverlay, new FrameLayout.LayoutParams(-1, -1));
        browserFrame.addView(browser, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams browserParams = new LinearLayout.LayoutParams(-1, 0, 1);
        browserParams.setMargins(dp(20), 0, dp(20), dp(16));
        root.addView(browserFrame, browserParams);
        SafeContent.set(this, root);

        web.clearCache(true);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);
        cookies.removeAllCookies(removed -> {
            if (!isFinishing()) web.loadUrl(signInUrl());
        });
        cookies.flush();
    }

    private void handleMessage(String raw) {
        if (finished || isFinishing()) return;
        try {
            JSONObject event = new JSONObject(raw);
            String type = event.optString("t");
            if ("verifying".equals(type)) {
                showVerificationOverlay("Checking your verification code…");
                checkSession();
                return;
            }
            if ("done".equals(type)) {
                confirmed = true;
                showVerificationOverlay("Finishing Mozilla sign-in…");
                if (sessionToken != null) saveAccount();
                return;
            }
            if (!"login".equals(type)) return;
            JSONObject account = event.optJSONObject("account");
            if (account == null) return;
            String nextToken = account.optString("sessionToken", "");
            String nextEmail = account.optString("email", "");
            String nextUid = account.optString("uid", "");
            if (!nextToken.matches("(?i)[0-9a-f]{64}") || !nextEmail.contains("@")
                    || nextEmail.length() > 320 || nextUid.isEmpty() || nextUid.length() > 256
                    || hasControls(nextEmail) || hasControls(nextUid)) return;
            sessionToken = nextToken.toLowerCase(java.util.Locale.ROOT);
            email = nextEmail;
            uid = nextUid;
            if (account.optBoolean("verified") || confirmed) {
                saveAccount();
            } else {
                if (verificationOverlay.getVisibility() != View.VISIBLE) {
                    message.setText("Confirm your Mozilla account. Foxray is checking its status…");
                }
                verifyUntil = System.currentTimeMillis() + 120_000;
                checkSession();
            }
        } catch (Exception ignored) {
            hideVerificationOverlay();
            message.setText("Mozilla sign-in returned an invalid response. Try again.");
        }
    }

    private void showVerificationOverlay(String status) {
        if (finished || isFinishing()) return;
        message.setText(status);
        web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        verificationOverlay.setVisibility(View.VISIBLE);
        main.removeCallbacks(showVerificationPage);
        main.postDelayed(showVerificationPage, 6_000);
    }

    private void hideVerificationOverlay() {
        main.removeCallbacks(showVerificationPage);
        verificationOverlay.setVisibility(View.GONE);
        web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    private final class MozillaBridge {
        @JavascriptInterface public void postMessage(String nonce, String data) {
            if (nonce == null || !MessageDigest.isEqual(
                    nonce.getBytes(StandardCharsets.US_ASCII),
                    bridgeNonce.getBytes(StandardCharsets.US_ASCII))) return;
            runOnUiThread(() -> {
                Uri current = web == null ? null : Uri.parse(web.getUrl());
                if (accountsOrigin(current)) handleMessage(data);
            });
        }
    }

    private void checkSession() {
        if (checking || sessionToken == null || finished) return;
        main.removeCallbacks(checkSessionAgain);
        checking = true;
        String token = sessionToken;
        worker.execute(() -> {
            String result = NativeCore.verifyFxASession(token);
            main.post(() -> {
                checking = false;
                if (finished || isFinishing()) return;
                if ("VERIFIED".equals(result) || confirmed) {
                    saveAccount();
                } else if (System.currentTimeMillis() < verifyUntil) {
                    main.postDelayed(checkSessionAgain,
                        verificationOverlay.getVisibility() == View.VISIBLE ? 1_000 : 3_000);
                } else {
                    message.setText("Mozilla has not confirmed this sign-in yet. Finish verification, then try again.");
                }
            });
        });
    }

    private void saveAccount() {
        if (finished || sessionToken == null || email == null || uid == null) return;
        showVerificationOverlay("Finishing Mozilla sign-in…");
        try {
            JSONObject account = new JSONObject();
            account.put("email", email);
            account.put("uid", uid);
            account.put("sessionToken", sessionToken);
            account.put("verified", true);
            AccountVault.save(getApplicationContext(), account);
            AccountVault.clearPendingLogin(getApplicationContext());
            finished = true;
            setResult(RESULT_OK);
            finish();
        } catch (Exception error) {
            hideVerificationOverlay();
            message.setText("Foxray could not securely save this account.");
        }
    }

    private static String signInUrl() {
        try {
            SecureRandom random = new SecureRandom();
            byte[] bytes = new byte[32];
            random.nextBytes(bytes);
            String state = android.util.Base64.encodeToString(bytes,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            random.nextBytes(bytes);
            String verifier = android.util.Base64.encodeToString(bytes,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            String challenge = android.util.Base64.encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)),
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
            java.util.Arrays.fill(bytes, (byte) 0);
            return Uri.parse("https://accounts.firefox.com/").buildUpon()
                .appendQueryParameter("context", "oauth_webchannel_v1")
                .appendQueryParameter("service", "vpn")
                .appendQueryParameter("client_id", "5882386c6d801776")
                .appendQueryParameter("state", state)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("access_type", "offline")
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("action", "email")
                .appendQueryParameter("entrypoint", "foxhole")
                .build().toString();
        } catch (Exception ignored) {
            return "https://accounts.firefox.com/";
        }
    }

    private String channelScript() {
        return CHANNEL_SCRIPT.replace("__FOXHOLE_BRIDGE_NONCE__", JSONObject.quote(bridgeNonce));
    }

    private static String newBridgeNonce() {
        byte[] value = new byte[32];
        new SecureRandom().nextBytes(value);
        String nonce = android.util.Base64.encodeToString(value,
            android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
        java.util.Arrays.fill(value, (byte) 0);
        return nonce;
    }

    private static String browserUserAgent() {
        long days = java.util.concurrent.TimeUnit.MILLISECONDS.toDays(
            System.currentTimeMillis() - 1760400000000L);
        long version = Math.max(144, 144 + days / 28);
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:" + version
            + ".0) Gecko/20100101 Firefox/" + version + ".0";
    }

    private static boolean accountsOrigin(Uri uri) {
        return uri != null && "https".equals(uri.getScheme())
            && "accounts.firefox.com".equals(uri.getHost());
    }

    private static boolean under(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    private static boolean hasControls(String value) {
        return value.chars().anyMatch(Character::isISOControl);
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

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    @Override public void onBackPressed() {
        if (verificationOverlay != null && verificationOverlay.getVisibility() == View.VISIBLE) {
            hideVerificationOverlay();
            return;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        finish();
    }

    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (web != null) {
            web.stopLoading();
            web.removeJavascriptInterface("FoxholeBridge");
            web.destroy();
        }
        CookieManager.getInstance().removeAllCookies(null);
        CookieManager.getInstance().flush();
        worker.shutdownNow();
        super.onDestroy();
    }
}
