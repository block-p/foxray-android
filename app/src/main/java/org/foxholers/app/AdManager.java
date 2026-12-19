package org.foxholers.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.CountDownTimer;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Pluggable monetization manager tailored for sideloaded VPN APKs.
 *
 * Uses remote-configured sponsor cards and optional sandboxed HTTPS HTML banners
 * (e.g., A-Ads / Adsterra / direct advertiser tags) fetched from GET /v1/config,
 * avoiding third-party SDKs that ban non-Play-Store APKs. Automatically disables
 * ads on Android TV so D-pad navigation is never disrupted.
 */
final class AdManager {
    private static final String PREFS = "ad_state";
    private static final String KEY_REWARD_UNTIL = "reward_until_ms";
    private static final String KEY_LAST_INTERSTITIAL = "last_interstitial_ms";
    private static final int REWARD_COUNTDOWN_SECONDS = 5;

    interface AdProvider {
        void renderBanner(LinearLayout container, JSONObject config);
        void showRewarded(Activity activity, JSONObject config, Runnable onRewarded);
    }

    private final Context appContext;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AdProvider provider;
    private LinearLayout bannerContainer;
    private WebView activeWebView;

    AdManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.provider = new RemoteSponsorProvider();
    }

    static boolean isTelevision(Context context) {
        int uiMode = context.getResources().getConfiguration().uiMode;
        if ((uiMode & Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true;
        }
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
    }

    void attachBanner(LinearLayout container) {
        this.bannerContainer = container;
        if (isTelevision(appContext)) {
            container.setVisibility(View.GONE);
            return;
        }
        JSONObject cached = AccountBucketClient.loadCachedConfig(appContext);
        if (cached != null) {
            provider.renderBanner(container, cached);
        } else {
            container.setVisibility(View.GONE);
        }
    }

    void refreshConfig(Activity activity) {
        if (isTelevision(appContext)) return;
        executor.execute(() -> {
            JSONObject config = AccountBucketClient.fetchAndCacheConfig(appContext);
            if (config == null || activity.isFinishing() || activity.isDestroyed()) return;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed() || bannerContainer == null) return;
                provider.renderBanner(bannerContainer, config);
            });
        });
    }

    boolean isRewardedAccessActive() {
        JSONObject config = AccountBucketClient.loadCachedConfig(appContext);
        if (config == null || !config.optBoolean("rewarded_enabled", false)
            || !config.optBoolean("ad_enabled", true)) {
            return true;
        }
        long until = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_REWARD_UNTIL, 0L);
        return System.currentTimeMillis() < until;
    }

    void ensureRewardedOrShow(Activity activity, Runnable onReady) {
        if (isTelevision(activity)) {
            onReady.run();
            return;
        }
        JSONObject config = AccountBucketClient.loadCachedConfig(appContext);
        if (config == null || !config.optBoolean("ad_enabled", true)
            || !config.optBoolean("rewarded_enabled", false)
            || isRewardedAccessActive()) {
            onReady.run();
            return;
        }
        provider.showRewarded(activity, config, () -> {
            int minutes = Math.max(1, config.optInt("rewarded_duration_minutes", 120));
            long until = System.currentTimeMillis() + minutes * 60_000L;
            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_REWARD_UNTIL, until)
                .apply();
            onReady.run();
        });
    }

    void maybeShowInterstitial(Activity activity) {
        if (isTelevision(activity)) return;
        JSONObject config = AccountBucketClient.loadCachedConfig(appContext);
        if (config == null || !config.optBoolean("ad_enabled", true)) return;
        JSONObject sponsor = config.optJSONObject("sponsor_banner");
        if (sponsor == null || !sponsor.optBoolean("enabled", false)) return;
        int cooldownSec = Math.max(60, config.optInt("interstitial_cooldown_seconds", 600));
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long last = prefs.getLong(KEY_LAST_INTERSTITIAL, 0L);
        if (now - last < cooldownSec * 1000L) return;
        prefs.edit().putLong(KEY_LAST_INTERSTITIAL, now).apply();
        showSponsorDialog(activity, sponsor, false, null);
    }

    void destroy() {
        if (activeWebView != null) {
            activeWebView.destroy();
            activeWebView = null;
        }
        executor.shutdownNow();
    }

    private final class RemoteSponsorProvider implements AdProvider {
        @Override public void renderBanner(LinearLayout container, JSONObject config) {
            if (activeWebView != null) {
                activeWebView.destroy();
                activeWebView = null;
            }
            container.removeAllViews();
            if (!config.optBoolean("ad_enabled", true)) {
                container.setVisibility(View.GONE);
                return;
            }

            String htmlUrl = config.optString("banner_html_url", "").trim();
            boolean bannerEnabled = config.optBoolean("banner_enabled", false);
            if (bannerEnabled && htmlUrl.startsWith("https://")) {
                WebView webView = createBannerWebView(container.getContext(), htmlUrl);
                activeWebView = webView;
                container.addView(webView, new LinearLayout.LayoutParams(-1, dp(container.getContext(), 56)));
                container.setVisibility(View.VISIBLE);
                return;
            }

            JSONObject sponsor = config.optJSONObject("sponsor_banner");
            if (sponsor != null && sponsor.optBoolean("enabled", false)) {
                View card = createSponsorCard(container.getContext(), sponsor);
                container.addView(card, new LinearLayout.LayoutParams(-1, -2));
                container.setVisibility(View.VISIBLE);
                return;
            }

            container.setVisibility(View.GONE);
        }

        @Override public void showRewarded(Activity activity, JSONObject config, Runnable onRewarded) {
            JSONObject sponsor = config.optJSONObject("sponsor_banner");
            if (sponsor == null || !sponsor.optBoolean("enabled", false)) {
                onRewarded.run();
                return;
            }
            showSponsorDialog(activity, sponsor, true, onRewarded);
        }
    }

    private WebView createBannerWebView(Context context, String url) {
        WebView web = new WebView(context);
        web.setBackgroundColor(Ui.BG);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setDomStorageEnabled(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri != null && "https".equalsIgnoreCase(uri.getScheme())) {
                    openExternal(context, uri.toString());
                }
                return true;
            }
        });
        web.loadUrl(url);
        return web;
    }

    private View createSponsorCard(Context context, JSONObject sponsor) {
        String title = sponsor.optString("title", "");
        String subtitle = sponsor.optString("subtitle", "");
        String cta = sponsor.optString("cta", "Open");
        String url = sponsor.optString("url", "");

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        row.setBackground(Ui.shape(context, Ui.SURFACE, Ui.BORDER, 8));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView badge = new TextView(context);
        badge.setText("AD");
        badge.setTextSize(10);
        badge.setTextColor(Ui.TEXT_3);
        badge.setTypeface(Ui.sansBold(context));
        badge.setLetterSpacing(0.08f);
        textCol.addView(badge);

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(14);
        titleView.setTextColor(Ui.TEXT);
        titleView.setTypeface(Ui.sansBold(context));
        titleView.setSingleLine(true);
        textCol.addView(titleView);

        if (!subtitle.isEmpty()) {
            TextView sub = new TextView(context);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(Ui.TEXT_2);
            sub.setSingleLine(true);
            sub.setTypeface(Ui.sans(context));
            textCol.addView(sub);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));

        TextView button = new TextView(context);
        button.setText(cta);
        button.setTextSize(13);
        button.setTypeface(Ui.sansBold(context));
        button.setTextColor(Ui.ON_ACCENT);
        button.setPadding(dp(context, 12), dp(context, 7), dp(context, 12), dp(context, 7));
        button.setBackground(Ui.shape(context, Ui.ACCENT, Ui.ACCENT, 8));
        row.addView(button, new LinearLayout.LayoutParams(-2, -2));

        row.setOnClickListener(v -> openExternal(context, url));
        return row;
    }

    private void showSponsorDialog(Activity activity, JSONObject sponsor, boolean rewarded, Runnable onDone) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            if (onDone != null) onDone.run();
            return;
        }
        String title = sponsor.optString("title", "Sponsored");
        String subtitle = sponsor.optString("subtitle", "");
        String cta = sponsor.optString("cta", "Visit");
        String url = sponsor.optString("url", "");

        AlertDialog dialog = new AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(subtitle.isEmpty() ? "Support free Foxray access." : subtitle)
            .setNeutralButton(cta, (d, w) -> openExternal(activity, url))
            .setPositiveButton(rewarded ? "Continue (" + REWARD_COUNTDOWN_SECONDS + "s)" : "Close",
                (d, w) -> { if (onDone != null) onDone.run(); })
            .setCancelable(!rewarded)
            .create();
        dialog.show();

        if (rewarded) {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            positive.setEnabled(false);
            CountDownTimer timer = new CountDownTimer(REWARD_COUNTDOWN_SECONDS * 1000L, 1000L) {
                @Override public void onTick(long ms) {
                    long sec = Math.max(1, (ms + 999) / 1000);
                    positive.setText("Continue (" + sec + "s)");
                }
                @Override public void onFinish() {
                    positive.setText("Continue");
                    positive.setEnabled(true);
                }
            };
            dialog.setOnDismissListener(d -> timer.cancel());
            timer.start();
        }
    }

    private static void openExternal(Context context, String url) {
        if (url == null || !url.startsWith("https://")) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (RuntimeException ignored) {}
    }

    private static GradientDrawable shape(Context context, int fill, int stroke, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setStroke(dp(context, 1), stroke);
        drawable.setCornerRadius(dp(context, radiusDp));
        return drawable;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
