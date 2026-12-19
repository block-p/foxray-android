package org.foxholers.app;

import android.app.Activity;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.pm.ApplicationInfo;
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
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.ImageView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import android.os.Bundle;
import android.net.VpnService;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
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
    private TextView current, connectionDetail, connectLabel, ipTypeValue, ipValue, networkValue;
    private FrameLayout connect;
    private ImageView connectIcon, currentFlag;
    private View signalIndicator;
    private FrameLayout signalTrack;
    private ValueAnimator signalAnimator;
    private TextView downloadRateValue, uploadRateValue, downloadTotalValue, uploadTotalValue;
    private LinearLayout updateCard, connectionCard, appUsageCard, appUsageBody, appUsageRows, adBannerContainer;
    private TextView locationValue;
    private LinearLayout locationRow;
    private android.app.Dialog locationDialog;
    private LinearLayout locationSheetView;
    private ScrollView locationScroll;
    private TextView locationNotice;
    private AdManager adManager;
    private boolean claimingAccount;
    private android.app.Dialog accountDialog;
    private LinearLayout accountChip;
    private ImageView accountIcon;
    private TextView accountLabel;
    private View accountDot;
    private static final int ACCOUNT_DIALOG_PRIMARY = 0;
    private static final int ACCOUNT_DIALOG_SECONDARY = 1;
    private static final int ACCOUNT_DIALOG_DANGER = 2;
    private static final int ACCOUNT_DIALOG_TERTIARY = 3;

    private static final int C_BG = 0xff0b0d0c;
    private static final int C_SURFACE = 0xff121513;
    private static final int C_SURFACE_2 = 0xff171b18;
    private static final int C_BORDER = 0xff242a25;
    private static final int C_TEXT = 0xfff4f7f3;
    private static final int C_TEXT_2 = 0xffa3ada5;
    private static final int C_TEXT_3 = 0xff8a938c;
    private static final int C_ACCENT = 0xffc6ff7a;
    private static final int C_ACCENT_PRESS = 0xffb4f06a;
    private static final int C_ON_ACCENT = 0xff0b0d0c;
    private static final int C_WARNING = 0xffffc857;
    private static final int C_DANGER = 0xffff6b5e;

    private Typeface uiTypeface, uiMediumTypeface, uiBoldTypeface, monoTypeface, monoMediumTypeface;

    private static final class AccountDialogAction {
        final String label;
        final int style;
        final Runnable action;

        AccountDialogAction(String label, int style, Runnable action) {
            this.label = label;
            this.style = style;
            this.action = action;
        }
    }
    private TextView updateTitle, updateSubtitle;
    private Button updateAction;
    private AppUpdater.ReleaseInfo availableUpdate;
    private AppUpdater.ReadyUpdate readyUpdate;
    private boolean updateStateLoaded;
    private boolean resumed;
    private static final String UPDATE_STORE = "app_update";
    private static final String PENDING_UPDATE = "pending_version";
    private AppUpdater.DownloadCancellation activeDownload;
    private ImageView appUsageChevron, appUsageRefreshIcon, ipRefreshIcon;
    private FrameLayout appUsageRefreshButton, ipRefreshButton;
    private ValueAnimator connectPulse;
    private ObjectAnimator appUsageRefreshAnimation, ipRefreshAnimation;
    private String selected;
    private String connectionState = "Disconnected";
    private String connectionLabel = "";
    private String fullExitIp = "";
    private String currentFlagCode = "";
    private boolean busy;
    private boolean ipRevealed;
    private boolean appUsageExpanded;
    private boolean appUsageLoading;
    private int appUsageGeneration;
    private EditText appUsageSearch;
    private String appUsageQuery = "";
    private String appUsageSignature = "";
    private List<AppUsageEntry> appUsageEntries;
    private final List<TextView> appUsageTotalViews = new ArrayList<>();
    private final Map<Integer, ResolvedApp> resolvedApps = new HashMap<>();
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
            String errorCode = intent.getStringExtra(FoxholeVpnService.EXTRA_ERROR_CODE);
            String error = intent.getStringExtra(FoxholeVpnService.EXTRA_ERROR);
            if (errorCode != null && AccountBucketClient.isPoolUnavailableCode(errorCode)) {
                FoxholeVpnService.takePendingPoolErrorCode();
                showAccountUnavailableDialog(errorCode, MainActivity.this::onConnect, true);
            } else if (error != null) {
                Toast.makeText(MainActivity.this, AccountBucketClient.stripErrorTag(error), Toast.LENGTH_LONG).show();
            }
        }
    };

    private void syncVpnState() {
        boolean wasConnected = "Connected".equals(connectionState);
        if (FoxholeVpnService.connected) {
            String label = (FoxholeVpnService.recovering ? "Reconnecting · " : "")
                + FoxholeVpnService.activeCountry;
            if (!wasConnected || !label.equals(connectionLabel)) {
                setConnectionHeader(label, FoxholeVpnService.activeCountryCode, true);
            }
            updateIp(FoxholeVpnService.activeIp, FoxholeVpnService.activePlace, FoxholeVpnService.activeNetwork);
            updateTraffic(FoxholeVpnService.downloadBytes, FoxholeVpnService.uploadBytes,
                FoxholeVpnService.downloadRate, FoxholeVpnService.uploadRate);
            if (!wasConnected) {
                if (busy) cancelRegionRefresh();
                load();
            }
            if (appUsageExpanded && !appUsageLoading) loadAppUsage();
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
        final Drawable icon;
        final long bytes;
        AppUsageEntry(String name, String packageName, Drawable icon, long bytes) {
            this.name = name;
            this.packageName = packageName;
            this.icon = icon;
            this.bytes = bytes;
        }
    }

    private static final class ResolvedApp {
        final String name, packageName;
        final Drawable icon;
        ResolvedApp(String name, String packageName, Drawable icon) {
            this.name = name;
            this.packageName = packageName;
            this.icon = icon;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        NativeCore.configureRegionCache(this);
        loadFonts();
        pendingConnect = state != null && state.getBoolean(STATE_PENDING_CONNECT, false);
        getWindow().setStatusBarColor(C_BG);
        getWindow().setNavigationBarColor(C_BG);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(C_BG);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = column();
        root.setPadding(dp(20), dp(14), dp(20), dp(28));
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        LinearLayout header = row();
        header.setPadding(dp(20), dp(8), dp(20), dp(8));
        header.setBackgroundColor(C_BG);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_foxray_mark);
        mark.setColorFilter(C_ON_ACCENT);
        mark.setPadding(dp(5), dp(5), dp(5), dp(5));
        mark.setBackground(shape(C_ACCENT, C_ACCENT, 8));
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark, size(32, 32));
        TextView brand = text("foxray", 19);
        brand.setTypeface(uiBoldTypeface);
        brand.setLetterSpacing(-0.02f);
        brand.setSingleLine(true);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        brandParams.leftMargin = dp(10);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(brand, brandParams);

        ImageView splitApps = new ImageView(this);
        splitApps.setImageResource(R.drawable.ic_split);
        splitApps.setColorFilter(C_TEXT_2);
        splitApps.setPadding(dp(12), dp(12), dp(12), dp(12));
        splitApps.setContentDescription("Routing and split tunneling");
        splitApps.setTooltipText("Split tunneling");
        splitApps.setFocusable(true);
        splitApps.setBackground(focusBackground(C_SURFACE, C_BORDER, C_SURFACE_2, C_ACCENT, 8));
        splitApps.setOnClickListener(v -> startActivity(new Intent(this, AppRoutingActivity.class)));
        accountChip = row();
        accountChip.setPadding(dp(12), 0, dp(12), 0);
        accountChip.setBackground(focusBackground(C_SURFACE, C_BORDER, C_SURFACE_2, C_ACCENT, 8));
        accountChip.setFocusable(true);
        accountChip.setClickable(true);
        accountChip.setOnClickListener(v -> accountAction());
        accountDot = new View(this);
        accountDot.setBackground(circle(C_TEXT_3));
        accountChip.addView(accountDot, size(8, 8));
        accountIcon = iconView(R.drawable.ic_account, C_ACCENT, 12);
        accountIcon.setVisibility(View.GONE);
        accountChip.addView(accountIcon, size(48, 48));
        accountLabel = text("Sign in", 13);
        accountLabel.setTypeface(uiMediumTypeface);
        accountLabel.setTextColor(C_TEXT_2);
        LinearLayout.LayoutParams accountLabelParams = new LinearLayout.LayoutParams(-2, -2);
        accountLabelParams.leftMargin = dp(7);
        accountChip.addView(accountLabel, accountLabelParams);
        LinearLayout.LayoutParams accountChipParams = size(-2, 48);
        accountChipParams.rightMargin = dp(8);
        header.addView(accountChip, accountChipParams);
        header.addView(splitApps, size(48, 48));

        updateCard = updateCard();
        updateCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams updateParams = size(-1, -2);
        updateParams.topMargin = dp(12);
        root.addView(updateCard, updateParams);

        connectionCard = column();
        connectionCard.setPadding(dp(20), dp(20), dp(20), dp(18));
        connectionCard.setBackground(shape(C_SURFACE, C_BORDER, 8));

        current = text("Not connected", 32);
        current.setTypeface(uiBoldTypeface);
        current.setLetterSpacing(-0.015f);
        current.setLineSpacing(dp(0), 1.05f);
        LinearLayout.LayoutParams currentParams = new LinearLayout.LayoutParams(-1, -2);
        connectionCard.addView(current, currentParams);

        LinearLayout detailRow = row();
        currentFlag = new ImageView(this);
        currentFlag.setScaleType(ImageView.ScaleType.CENTER_CROP);
        currentFlag.setVisibility(View.GONE);
        currentFlag.setBackground(shape(C_SURFACE_2, C_BORDER, 4));
        currentFlag.setClipToOutline(true);
        detailRow.addView(currentFlag, size(30, 22));
        connectionDetail = text("Tap Connect to start", 14);
        connectionDetail.setTextColor(C_TEXT_2);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(0, -2, 1);
        detailParams.leftMargin = dp(10);
        detailRow.addView(connectionDetail, detailParams);
        LinearLayout.LayoutParams detailRowParams = new LinearLayout.LayoutParams(-1, -2);
        detailRowParams.topMargin = dp(8);
        connectionCard.addView(detailRow, detailRowParams);

        connect = new FrameLayout(this);
        connect.setFocusable(true);
        connect.setClickable(true);
        connect.setOnClickListener(v -> onConnect());
        connectIcon = new ImageView(this);
        connectIcon.setImageResource(R.drawable.ic_power);
        connectLabel = text("Connect", 15);
        connectLabel.setTypeface(uiBoldTypeface);
        LinearLayout connectContent = row();
        connectContent.setGravity(Gravity.CENTER);
        connectContent.addView(connectIcon, size(22, 22));
        LinearLayout.LayoutParams connectLabelParams = new LinearLayout.LayoutParams(-2, -2);
        connectLabelParams.leftMargin = dp(10);
        connectContent.addView(connectLabel, connectLabelParams);
        connect.addView(connectContent, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        LinearLayout.LayoutParams connectParams = new LinearLayout.LayoutParams(-1, dp(56));
        connectParams.topMargin = dp(18);
        connectionCard.addView(connect, connectParams);

        signalTrack = new FrameLayout(this);
        signalTrack.setBackground(shape(C_BORDER, C_BORDER, 999));
        signalIndicator = new View(this);
        signalIndicator.setBackground(shape(C_ACCENT, C_ACCENT, 999));
        signalTrack.addView(signalIndicator, new FrameLayout.LayoutParams(dp(28), dp(2)));
        LinearLayout.LayoutParams signalParams = new LinearLayout.LayoutParams(-1, dp(2));
        signalParams.topMargin = dp(14);
        connectionCard.addView(signalTrack, signalParams);
        signalTrack.post(() -> positionSignal());

        View dataDivider = divider();
        LinearLayout.LayoutParams dataDividerParams = new LinearLayout.LayoutParams(-1, dp(1));
        dataDividerParams.topMargin = dp(16);
        connectionCard.addView(dataDivider, dataDividerParams);

        LinearLayout details = row();
        details.setPadding(0, dp(14), 0, 0);
        LinearLayout ipColumn = column();
        ipTypeValue = micro("IP");
        ipColumn.addView(ipTypeValue);
        ipValue = text("—", 15);
        ipValue.setTypeface(monoMediumTypeface);
        ipValue.setSingleLine(true);
        ipValue.setEllipsize(TextUtils.TruncateAt.END);
        ipValue.setFocusable(true);
        ipValue.setGravity(Gravity.CENTER_VERTICAL);
        ipValue.setContentDescription("IP address hidden");
        ipValue.setOnClickListener(v -> toggleIpVisibility());
        LinearLayout.LayoutParams ipParams = new LinearLayout.LayoutParams(-1, dp(26));
        ipParams.topMargin = dp(2);
        ipColumn.addView(ipValue, ipParams);
        details.addView(ipColumn, new LinearLayout.LayoutParams(0, -2, 1.5f));

        View dv1 = divider();
        LinearLayout.LayoutParams dv1Params = new LinearLayout.LayoutParams(dp(1), dp(34));
        dv1Params.leftMargin = dp(8);
        dv1Params.rightMargin = dp(8);
        details.addView(dv1, dv1Params);

        LinearLayout networkColumn = column();
        TextView networkLabel = micro("NETWORK");
        networkColumn.addView(networkLabel);
        networkValue = text("—", 15);
        networkValue.setTypeface(monoMediumTypeface);
        networkValue.setSingleLine(true);
        networkValue.setEllipsize(TextUtils.TruncateAt.END);
        networkValue.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams netParams = new LinearLayout.LayoutParams(-1, dp(26));
        netParams.topMargin = dp(2);
        networkColumn.addView(networkValue, netParams);
        details.addView(networkColumn, new LinearLayout.LayoutParams(0, -2, 1f));

        ipRefreshButton = new FrameLayout(this);
        ipRefreshButton.setContentDescription("New exit IP");
        ipRefreshButton.setFocusable(true);
        ipRefreshButton.setClickable(true);
        ipRefreshButton.setBackground(focusBackground(Color.TRANSPARENT, Color.TRANSPARENT, C_SURFACE_2, C_ACCENT, 8));
        ipRefreshButton.setOnClickListener(v -> refreshIp());
        LinearLayout refreshContent = row();
        refreshContent.setGravity(Gravity.CENTER);
        ipRefreshIcon = new ImageView(this);
        ipRefreshIcon.setImageResource(R.drawable.ic_refresh);
        ipRefreshIcon.setColorFilter(C_TEXT_2);
        refreshContent.addView(ipRefreshIcon, size(16, 16));
        TextView refreshLabel = text("New IP", 12);
        refreshLabel.setTypeface(uiMediumTypeface);
        refreshLabel.setTextColor(C_TEXT_2);
        LinearLayout.LayoutParams refreshLabelParams = new LinearLayout.LayoutParams(-2, -2);
        refreshLabelParams.leftMargin = dp(5);
        refreshContent.addView(refreshLabel, refreshLabelParams);
        ipRefreshButton.addView(refreshContent, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        LinearLayout.LayoutParams detailRefreshParams = size(76, 40);
        detailRefreshParams.leftMargin = dp(8);
        details.addView(ipRefreshButton, detailRefreshParams);
        connectionCard.addView(details);

        LinearLayout.LayoutParams cardParams = size(-1, -2);
        cardParams.topMargin = dp(20);
        root.addView(connectionCard, cardParams);

        View trafficTop = divider();
        LinearLayout.LayoutParams trafficTopParams = new LinearLayout.LayoutParams(-1, dp(1));
        trafficTopParams.topMargin = dp(22);
        root.addView(trafficTop, trafficTopParams);
        LinearLayout traffic = trafficCard();
        LinearLayout.LayoutParams trafficParams = size(-1, -2);
        trafficParams.topMargin = dp(12);
        root.addView(traffic, trafficParams);
        View trafficBottom = divider();
        LinearLayout.LayoutParams trafficBottomParams = new LinearLayout.LayoutParams(-1, dp(1));
        trafficBottomParams.topMargin = dp(14);
        root.addView(trafficBottom, trafficBottomParams);

        locationRow = row();
        locationRow.setPadding(dp(16), dp(12), dp(14), dp(12));
        locationRow.setMinimumHeight(dp(60));
        locationRow.setBackground(focusBackground(C_SURFACE, C_BORDER, C_SURFACE_2, C_ACCENT, 8));
        locationRow.setFocusable(true);
        locationRow.setClickable(true);
        locationRow.setContentDescription("Choose VPN location");
        locationRow.setOnClickListener(v -> showLocationSheet());
        ImageView pin = new ImageView(this);
        pin.setImageResource(R.drawable.ic_location);
        pin.setColorFilter(C_TEXT_2);
        pin.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        locationRow.addView(pin, size(20, 20));
        LinearLayout locationText = column();
        LinearLayout.LayoutParams locationTextParams = new LinearLayout.LayoutParams(0, -2, 1);
        locationTextParams.leftMargin = dp(12);
        TextView locationLabel = micro("LOCATION");
        locationText.addView(locationLabel);
        locationValue = text("Fastest", 15);
        locationValue.setTypeface(uiMediumTypeface);
        locationValue.setSingleLine(true);
        locationValue.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams locationValueParams = new LinearLayout.LayoutParams(-1, -2);
        locationValueParams.topMargin = dp(1);
        locationText.addView(locationValue, locationValueParams);
        locationRow.addView(locationText, locationTextParams);
        ImageView locationChevron = new ImageView(this);
        locationChevron.setImageResource(R.drawable.ic_chevron_right);
        locationChevron.setColorFilter(C_TEXT_3);
        locationChevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        locationRow.addView(locationChevron, size(20, 20));
        LinearLayout.LayoutParams locationRowParams = size(-1, -2);
        locationRowParams.topMargin = dp(16);
        root.addView(locationRow, locationRowParams);

        appUsageCard = appUsageCard();
        appUsageCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams appUsageParams = size(-1, -2);
        appUsageParams.topMargin = dp(10);
        root.addView(appUsageCard, appUsageParams);

        buildLocationSheet();

        LinearLayout page = column();
        page.setBackgroundColor(C_BG);
        page.addView(header, new LinearLayout.LayoutParams(-1, -2));
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        adBannerContainer = column();
        adBannerContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams bannerParams = size(-1, -2);
        page.addView(adBannerContainer, bannerParams);
        adManager = new AdManager(this);
        adManager.attachBanner(adBannerContainer);
        adManager.refreshConfig(this);
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        if (screenWidthDp > 760) {
            FrameLayout host = new FrameLayout(this);
            host.setBackgroundColor(C_BG);
            host.addView(page, new FrameLayout.LayoutParams(dp(760), -1, Gravity.CENTER));
            SafeContent.set(this, host);
        } else {
            SafeContent.set(this, page);
        }
        if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            connect.requestFocus();
        }
        updateAccount();
        render();
        syncVpnState();
        worker.execute(() -> {
            List<Region> cached = decodeRegions(NativeCore.regions(0));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!cached.isEmpty() && regions.isEmpty()) {
                    regions.addAll(cached);
                    render();
                }
                syncVpnState();
                if (!busy) load();
            });
        });
        checkForUpdate();
    }

    private LinearLayout updateCard() {
        LinearLayout view = row();
        view.setPadding(dp(16), dp(12), dp(12), dp(12));
        view.setBackground(shape(C_SURFACE, C_BORDER, 8));
        LinearLayout info = column();
        updateTitle = text("Update available", 14);
        updateTitle.setTypeface(uiBoldTypeface);
        updateTitle.setTextColor(C_TEXT);
        info.addView(updateTitle, size(-1, -2));
        updateSubtitle = text("", 12);
        updateSubtitle.setTextColor(C_TEXT_2);
        LinearLayout.LayoutParams subtitleParams = size(-1, -2);
        subtitleParams.topMargin = dp(2);
        info.addView(updateSubtitle, subtitleParams);
        view.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        updateAction = new Button(this);
        updateAction.setText("Update");
        updateAction.setTextSize(13);
        updateAction.setAllCaps(false);
        updateAction.setTypeface(uiBoldTypeface);
        updateAction.setTextColor(C_ON_ACCENT);
        updateAction.setBackground(focusBackground(C_ACCENT, C_ACCENT, C_ACCENT_PRESS, C_ACCENT_PRESS, 8));
        updateAction.setPadding(dp(14), 0, dp(14), 0);
        updateAction.setOnClickListener(v -> startUpdate());
        LinearLayout.LayoutParams btnParams = size(-2, 40);
        btnParams.leftMargin = dp(12);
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
        return shape(color, border, radius, 1);
    }
    private GradientDrawable shape(int color, int border, int radius, int strokeDp) {
        GradientDrawable view = new GradientDrawable(); view.setColor(color);
        view.setCornerRadius(dp(radius));
        if (border != Color.TRANSPARENT) view.setStroke(dp(strokeDp), border);
        return view;
    }
    private GradientDrawable circle(int color) {
        GradientDrawable view = new GradientDrawable();
        view.setShape(GradientDrawable.OVAL);
        view.setColor(color);
        return view;
    }
    private StateListDrawable focusBackground(int normal, int normalBorder, int focused,
                                               int focusedBorder, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, shape(focused, focusedBorder, radius, 2));
        states.addState(new int[]{android.R.attr.state_focused}, shape(focused, focusedBorder, radius, 2));
        states.addState(new int[]{}, shape(normal, normalBorder, radius));
        return states;
    }
    private View divider() {
        View line = new View(this);
        line.setBackgroundColor(C_BORDER);
        return line;
    }
    private void loadFonts() {
        uiTypeface = getResources().getFont(R.font.space_grotesk_regular);
        uiMediumTypeface = getResources().getFont(R.font.space_grotesk_medium);
        uiBoldTypeface = getResources().getFont(R.font.space_grotesk_bold);
        monoTypeface = getResources().getFont(R.font.ibm_plex_mono_regular);
        monoMediumTypeface = getResources().getFont(R.font.ibm_plex_mono_medium);
    }
    private TextView micro(String label) {
        TextView view = text(label, 11);
        view.setTypeface(uiMediumTypeface);
        view.setTextColor(C_TEXT_3);
        view.setLetterSpacing(0.08f);
        return view;
    }
    private ImageView iconView(int res, int color, int paddingDp) {
        ImageView view = new ImageView(this);
        view.setImageResource(res);
        view.setColorFilter(color);
        view.setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp));
        return view;
    }
    private boolean animationsEnabled() {
        try {
            return Settings.Global.getFloat(getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
        } catch (Throwable ignored) {
            return true;
        }
    }
    private LinearLayout card() {
        LinearLayout view = column(); view.setPadding(dp(20), dp(20), dp(20), dp(20));
        view.setBackground(shape(C_SURFACE, C_BORDER, 8)); return view;
    }
    private LinearLayout trafficCard() {
        LinearLayout view = column();
        view.addView(micro("TRAFFIC"));
        LinearLayout values = row();
        values.addView(trafficColumn("Download", true), new LinearLayout.LayoutParams(0, -2, 1));
        values.addView(trafficColumn("Upload", false), new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams valuesParams = size(-1, -2); valuesParams.topMargin = dp(8);
        view.addView(values, valuesParams);
        return view;
    }

    private LinearLayout appUsageCard() {
        LinearLayout view = card();
        LinearLayout heading = row();
        heading.setMinimumHeight(dp(48));
        TextView title = text("Apps via VPN", 15);
        title.setTypeface(uiMediumTypeface);
        heading.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        appUsageRefreshButton = new FrameLayout(this);
        appUsageRefreshButton.setFocusable(true);
        appUsageRefreshButton.setClickable(true);
        appUsageRefreshButton.setContentDescription("Refresh app usage");
        appUsageRefreshButton.setBackground(focusBackground(Color.TRANSPARENT, Color.TRANSPARENT, C_SURFACE_2, C_ACCENT, 8));
        appUsageRefreshIcon = new ImageView(this);
        appUsageRefreshIcon.setImageResource(R.drawable.ic_refresh);
        appUsageRefreshIcon.setColorFilter(C_TEXT_3);
        FrameLayout.LayoutParams refreshIconParams = new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER);
        appUsageRefreshButton.addView(appUsageRefreshIcon, refreshIconParams);
        heading.addView(appUsageRefreshButton, size(48, 48));
        appUsageRefreshButton.setOnClickListener(v -> {
            if (!appUsageExpanded) toggleAppUsage();
            else loadAppUsage();
        });

        appUsageChevron = new ImageView(this);
        appUsageChevron.setImageResource(R.drawable.ic_expand);
        appUsageChevron.setColorFilter(C_TEXT_3);
        LinearLayout.LayoutParams chevronParams = size(20, 20);
        chevronParams.leftMargin = dp(4);
        heading.addView(appUsageChevron, chevronParams);
        heading.setFocusable(true);
        heading.setContentDescription("Show per-app data usage");
        heading.setOnClickListener(v -> toggleAppUsage());
        view.addView(heading);

        appUsageBody = column();
        appUsageBody.setVisibility(View.GONE);
        TextView note = text("This session · traffic routed through Foxray VPN.", 12);
        note.setTextColor(C_TEXT_3);
        LinearLayout.LayoutParams noteParams = size(-1, -2);
        noteParams.topMargin = dp(4);
        appUsageBody.addView(note, noteParams);

        appUsageSearch = new EditText(this);
        appUsageSearch.setHint("Search apps");
        appUsageSearch.setHintTextColor(C_TEXT_3);
        appUsageSearch.setTextColor(C_TEXT);
        appUsageSearch.setTextSize(14);
        appUsageSearch.setSingleLine(true);
        appUsageSearch.setTypeface(uiTypeface);
        appUsageSearch.setBackground(shape(C_SURFACE_2, C_BORDER, 8));
        appUsageSearch.setPadding(dp(12), 0, dp(12), 0);
        appUsageSearch.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        appUsageSearch.setCompoundDrawablePadding(dp(10));
        appUsageSearch.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(C_TEXT_3));
        appUsageSearch.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        appUsageSearch.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        appUsageSearch.setContentDescription("Search apps by name");
        appUsageSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                appUsageQuery = s == null ? "" : s.toString();
                renderAppUsage();
            }
        });
        LinearLayout.LayoutParams appSearchParams = size(-1, 44);
        appSearchParams.topMargin = dp(10);
        appUsageBody.addView(appUsageSearch, appSearchParams);

        appUsageRows = column();
        appUsageRows.setPadding(0, dp(4), 0, 0);
        LinearLayout.LayoutParams usageRowsParams = size(-1, -2);
        usageRowsParams.topMargin = dp(6);
        appUsageBody.addView(appUsageRows, usageRowsParams);
        view.addView(appUsageBody);
        return view;
    }

    private View trafficColumn(String label, boolean download) {
        LinearLayout column = column();
        LinearLayout heading = row();
        ImageView icon = new ImageView(this);
        icon.setImageResource(download ? R.drawable.ic_download : R.drawable.ic_upload);
        icon.setColorFilter(C_TEXT_2);
        heading.addView(icon, size(14, 14));
        TextView caption = text(label, 12);
        caption.setTextColor(C_TEXT_3);
        caption.setTypeface(uiMediumTypeface);
        LinearLayout.LayoutParams captionParams = size(-2, 20);
        captionParams.leftMargin = dp(6);
        caption.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(caption, captionParams);
        column.addView(heading);
        TextView rate = text("0 B/s", 17);
        rate.setTypeface(monoMediumTypeface);
        rate.setTextColor(C_TEXT);
        LinearLayout.LayoutParams rateParams = size(-1, -2); rateParams.topMargin = dp(3);
        column.addView(rate, rateParams);
        TextView total = text("0 B total", 11);
        total.setTypeface(monoTypeface);
        total.setTextColor(C_TEXT_3);
        LinearLayout.LayoutParams totalParams = size(-1, -2); totalParams.topMargin = dp(2);
        column.addView(total, totalParams);
        if (download) { downloadRateValue = rate; downloadTotalValue = total; }
        else { uploadRateValue = rate; uploadTotalValue = total; }
        return column;
    }

    private void setConnectionHeader(String label, String countryCode, boolean isConnected) {
        connectionLabel = label;
        connectionState = isConnected ? "Connected" : label;
        if (isConnected) {
            boolean reconnecting = label.startsWith("Reconnecting");
            String country = label.replaceFirst("^Reconnecting · ", "");
            current.setText(reconnecting ? "Reconnecting…" : "Connected");
            connectionDetail.setText(country);
            connectionDetail.setTextSize(20);
            connectionDetail.setTypeface(uiMediumTypeface);
            connectionDetail.setTextColor(C_TEXT);
            if (countryCode != null && countryCode.matches("(?i)[a-z]{2}")) {
                if (!countryCode.equalsIgnoreCase(currentFlagCode)) {
                    try (java.io.InputStream in = getAssets().open("wideflags/" + countryCode.toLowerCase(Locale.ROOT) + ".png")) {
                        currentFlag.setImageDrawable(android.graphics.drawable.Drawable.createFromStream(in, null));
                        currentFlagCode = countryCode;
                    } catch (java.io.IOException ignored) { currentFlagCode = ""; }
                }
                boolean showFlag = !currentFlagCode.isEmpty();
                currentFlag.setVisibility(showFlag ? View.VISIBLE : View.GONE);
                currentFlag.setContentDescription(showFlag ? country + " flag" : null);
                LinearLayout.LayoutParams detailParams = (LinearLayout.LayoutParams) connectionDetail.getLayoutParams();
                detailParams.leftMargin = showFlag ? dp(10) : 0;
                connectionDetail.setLayoutParams(detailParams);
            } else {
                currentFlag.setVisibility(View.GONE);
                currentFlagCode = "";
                LinearLayout.LayoutParams detailParams = (LinearLayout.LayoutParams) connectionDetail.getLayoutParams();
                detailParams.leftMargin = 0;
                connectionDetail.setLayoutParams(detailParams);
            }
            if (appUsageCard.getVisibility() != View.VISIBLE) resetAppUsage();
            appUsageCard.setVisibility(View.VISIBLE);
        } else {
            boolean connecting = "Connecting".equals(label);
            boolean disconnecting = "Disconnecting".equals(label);
            current.setText(connecting ? "Connecting…" : disconnecting ? "Disconnecting…" : "Not connected");
            String target = selectedRegionName();
            connectionDetail.setText(connecting ? ("Fastest".equals(target) ? "Choosing the fastest location" : target)
                : disconnecting ? "Closing the tunnel" : "Tap Connect to start");
            connectionDetail.setTextSize(14);
            connectionDetail.setTypeface(uiTypeface);
            connectionDetail.setTextColor(C_TEXT_2);
            currentFlag.setVisibility(View.GONE);
            currentFlagCode = "";
            LinearLayout.LayoutParams detailParams = (LinearLayout.LayoutParams) connectionDetail.getLayoutParams();
            detailParams.leftMargin = 0;
            connectionDetail.setLayoutParams(detailParams);
            fullExitIp = "";
            ipRevealed = false;
            updateIp(null, null, null);
            appUsageExpanded = false;
            appUsageBody.setVisibility(View.GONE);
            appUsageChevron.setRotation(0);
            appUsageCard.setVisibility(View.GONE);
            resetAppUsage();
        }
        setIpRefreshEnabled(isConnected);
        setConnectionCardBackground(isConnected ? countryCode : null);
        updateConnectButton();
    }

    private String selectedRegionName() {
        if (selected == null) return "Fastest";
        for (Region region : regions) if (region.code.equals(selected)) return region.name;
        return selected;
    }

    private void setConnectionCardBackground(String countryCode) {
        if (connectionCard != null) connectionCard.setBackground(shape(C_SURFACE, C_BORDER, 8));
    }

    private void updateConnectButton() {
        if (connect == null) return;
        boolean connecting = "Connecting".equals(connectionState) || FoxholeVpnService.starting;
        boolean connected = "Connected".equals(connectionState);
        boolean disconnecting = FoxholeVpnService.disconnecting || "Disconnecting".equals(connectionState);
        connect.setEnabled(!disconnecting);
        String label;
        int background, border, focusedFill, focusedBorder, foreground;
        if (connecting) {
            label = "Cancel";
            background = C_ACCENT; border = C_ACCENT;
            focusedFill = C_ACCENT_PRESS; focusedBorder = C_ACCENT_PRESS;
            foreground = C_ON_ACCENT;
        } else if (connected) {
            label = "Disconnect";
            background = C_SURFACE_2; border = C_DANGER;
            focusedFill = C_SURFACE; focusedBorder = C_DANGER;
            foreground = C_DANGER;
        } else if (disconnecting) {
            label = "Disconnecting…";
            background = C_SURFACE_2; border = C_BORDER;
            focusedFill = C_SURFACE_2; focusedBorder = C_BORDER;
            foreground = C_TEXT_3;
        } else {
            label = "Connect";
            background = C_ACCENT; border = C_ACCENT;
            focusedFill = C_ACCENT_PRESS; focusedBorder = C_ACCENT_PRESS;
            foreground = C_ON_ACCENT;
        }
        if (connectLabel != null) {
            connectLabel.setText(label);
            connectLabel.setTextColor(foreground);
        }
        connectIcon.setColorFilter(foreground);
        connect.setBackground(focusBackground(background, border, focusedFill, focusedBorder, 8));
        connect.setAlpha(disconnecting ? 0.55f : 1f);
        connect.setContentDescription(disconnecting ? "Disconnecting VPN"
            : connecting ? "Cancel VPN connection"
            : connected ? "Disconnect VPN" : "Connect to VPN");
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
        if (connecting && animationsEnabled()) {
            if (!connectPulse.isStarted()) connectPulse.start();
        } else {
            if (connectPulse.isStarted()) connectPulse.cancel();
            connectIcon.setScaleX(1f);
            connectIcon.setScaleY(1f);
        }
        updateSignalRail();
    }

    private void updateSignalRail() {
        if (signalTrack == null || signalIndicator == null) return;
        boolean connecting = "Connecting".equals(connectionState) || FoxholeVpnService.starting;
        boolean connected = "Connected".equals(connectionState);
        if (connecting && animationsEnabled()) {
            signalIndicator.setAlpha(1f);
            if (signalAnimator == null) {
                signalAnimator = ValueAnimator.ofFloat(0f, 1f);
                signalAnimator.setDuration(1100);
                signalAnimator.setRepeatMode(ValueAnimator.REVERSE);
                signalAnimator.setRepeatCount(ValueAnimator.INFINITE);
                signalAnimator.addUpdateListener(animation -> {
                    if (signalTrack == null || signalIndicator == null) return;
                    int distance = signalTrack.getWidth() - signalIndicator.getWidth();
                    if (distance > 0) signalIndicator.setTranslationX((float) animation.getAnimatedValue() * distance);
                });
            }
            if (!signalAnimator.isStarted()) signalAnimator.start();
            return;
        }
        if (signalAnimator != null && signalAnimator.isStarted()) signalAnimator.cancel();
        signalTrack.post(() -> positionSignal());
    }

    private void positionSignal() {
        if (signalTrack == null || signalIndicator == null) return;
        boolean connecting = "Connecting".equals(connectionState) || FoxholeVpnService.starting;
        boolean connected = "Connected".equals(connectionState);
        int distance = signalTrack.getWidth() - signalIndicator.getWidth();
        if (distance <= 0) return;
        if (connecting) return;
        signalIndicator.setTranslationX(connected ? distance / 2f : 0f);
        signalIndicator.setAlpha(connected ? 1f : 0.35f);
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

    private void setIpRefreshEnabled(boolean enabled) {
        if (ipRefreshButton != null) {
            ipRefreshButton.setEnabled(enabled);
            ipRefreshButton.setAlpha(enabled ? 1f : 0.36f);
            ipRefreshIcon.setAlpha(1f);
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

    private void resetAppUsage() {
        appUsageGeneration++;
        appUsageEntries = null;
        appUsageSignature = "";
        appUsageLoading = false;
        appUsageQuery = "";
        appUsageTotalViews.clear();
        resolvedApps.clear();
        if (appUsageSearch != null && appUsageSearch.getText().length() > 0) appUsageSearch.setText("");
        if (appUsageRows != null) appUsageRows.removeAllViews();
        if (appUsageRefreshButton != null) appUsageRefreshButton.setEnabled(true);
        if (appUsageRefreshIcon != null) appUsageRefreshIcon.setAlpha(1f);
        appUsageRefreshAnimation = refreshRotation(appUsageRefreshIcon, appUsageRefreshAnimation, false);
    }

    private void loadAppUsage() {
        if (!FoxholeVpnService.connected || appUsageLoading) return;
        appUsageLoading = true;
        int generation = appUsageGeneration;
        appUsageRefreshButton.setEnabled(false);
        appUsageRefreshIcon.setAlpha(0.55f);
        appUsageRefreshAnimation = refreshRotation(appUsageRefreshIcon, appUsageRefreshAnimation, true);
        if (appUsageEntries == null) showAppUsagePlaceholder("Reading app traffic…");
        Map<Integer, long[]> snapshot = FoxholeVpnService.appTraffic;
        usageWorker.execute(() -> {
            List<AppUsageEntry> result = resolveAppUsage(snapshot);
            runOnUiThread(() -> {
                if (generation != appUsageGeneration) return;
                appUsageLoading = false;
                appUsageRefreshButton.setEnabled(true);
                appUsageRefreshIcon.setAlpha(1f);
                appUsageRefreshAnimation = refreshRotation(appUsageRefreshIcon, appUsageRefreshAnimation, false);
                if (isFinishing() || isDestroyed() || !appUsageExpanded || !FoxholeVpnService.connected) return;
                appUsageEntries = result;
                renderAppUsage();
            });
        });
    }

    private List<AppUsageEntry> resolveAppUsage(Map<Integer, long[]> snapshot) {
        List<AppUsageEntry> result = new ArrayList<>();
        if (snapshot == null || snapshot.isEmpty()) return result;
        PackageManager packageManager = getPackageManager();
        for (Map.Entry<Integer, long[]> item : snapshot.entrySet()) {
            Integer uid = item.getKey();
            long[] traffic = item.getValue();
            if (uid == null || traffic == null) continue;
            long bytes = Math.max(0L, traffic[0]) + Math.max(0L, traffic[1]);
            if (bytes <= 0) continue;
            ResolvedApp app = resolvedApps.get(uid);
            if (app == null) {
                app = resolveUid(packageManager, uid);
                if (app == null) continue;
                resolvedApps.put(uid, app);
            }
            result.add(new AppUsageEntry(app.name, app.packageName, app.icon, bytes));
        }
        result.sort((a, b) -> {
            int byUsage = Long.compare(b.bytes, a.bytes);
            return byUsage != 0 ? byUsage : a.name.compareToIgnoreCase(b.name);
        });
        return result;
    }

    private ResolvedApp resolveUid(PackageManager packageManager, int uid) {
        String[] packages = packageManager.getPackagesForUid(uid);
        if (packages == null || packages.length == 0) return null;
        String chosen = null;
        for (String packageName : packages) {
            if (packageName == null || packageName.equals(getPackageName())) continue;
            if (chosen == null) chosen = packageName;
            if (packageManager.getLaunchIntentForPackage(packageName) != null) {
                chosen = packageName;
                break;
            }
        }
        if (chosen == null) return null;
        try {
            ApplicationInfo info = packageManager.getApplicationInfo(chosen, 0);
            CharSequence label = packageManager.getApplicationLabel(info);
            Drawable icon;
            try { icon = packageManager.getApplicationIcon(chosen); }
            catch (PackageManager.NameNotFoundException missing) {
                icon = packageManager.getDefaultActivityIcon();
            }
            return new ResolvedApp(label.toString(), chosen, icon);
        } catch (PackageManager.NameNotFoundException ignored) {
            return null;
        }
    }

    private void showAppUsagePlaceholder(String message) {
        if (appUsageRows == null) return;
        String nextSignature = "placeholder:" + message;
        if (nextSignature.equals(appUsageSignature)) return;
        appUsageSignature = nextSignature;
        appUsageTotalViews.clear();
        appUsageRows.removeAllViews();
        TextView status = text(message, 12);
        status.setTextColor(C_TEXT_3);
        status.setPadding(0, dp(12), 0, dp(12));
        appUsageRows.addView(status, size(-1, -2));
    }

    private void renderAppUsage() {
        if (appUsageRows == null || appUsageEntries == null) return;
        if (!FoxholeVpnService.connected) {
            showAppUsagePlaceholder("Connect to see app traffic.");
            return;
        }
        String needle = appUsageQuery.trim().toLowerCase(Locale.ROOT);
        List<AppUsageEntry> filtered = new ArrayList<>();
        for (AppUsageEntry entry : appUsageEntries) {
            if (needle.isEmpty()
                || entry.name.toLowerCase(Locale.ROOT).contains(needle)
                || entry.packageName.toLowerCase(Locale.ROOT).contains(needle)) {
                filtered.add(entry);
            }
        }
        if (filtered.isEmpty()) {
            showAppUsagePlaceholder(appUsageEntries.isEmpty()
                ? "No app traffic yet. Apps using Foxray VPN will appear here."
                : "No apps match your search.");
            return;
        }
        StringBuilder signature = new StringBuilder();
        for (AppUsageEntry entry : filtered) signature.append(entry.packageName).append('|');
        String nextSignature = signature.toString();
        if (nextSignature.equals(appUsageSignature)) {
            for (int i = 0; i < filtered.size() && i < appUsageTotalViews.size(); i++) {
                appUsageTotalViews.get(i).setText(formatBytes(filtered.get(i).bytes));
            }
            return;
        }
        appUsageSignature = nextSignature;
        appUsageTotalViews.clear();
        appUsageRows.removeAllViews();
        for (AppUsageEntry entry : filtered) {
            LinearLayout item = row();
            item.setPadding(dp(9), 0, dp(9), 0);
            item.setBackground(shape(C_SURFACE_2, C_BORDER, 8));
            ImageView appIcon = new ImageView(this);
            if (entry.icon != null) appIcon.setImageDrawable(entry.icon);
            else appIcon.setImageResource(android.R.drawable.sym_def_app_icon);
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
            total.setTypeface(monoMediumTypeface);
            total.setTextColor(C_ACCENT);
            total.setGravity(Gravity.CENTER_VERTICAL);
            item.addView(total, size(-2, 42));
            appUsageTotalViews.add(total);
            LinearLayout.LayoutParams itemParams = size(-1, 48);
            itemParams.bottomMargin = dp(6);
            appUsageRows.addView(item, itemParams);
        }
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
        if (AccountVault.isBucketAccount(account)) {
            if (accountLabel != null) accountLabel.setVisibility(View.GONE);
            if (accountDot != null) accountDot.setVisibility(View.GONE);
            if (accountIcon != null) accountIcon.setVisibility(View.VISIBLE);
            if (accountChip != null) {
                accountChip.setPadding(0, 0, 0, 0);
                accountChip.setContentDescription("Auto account active");
                accountChip.setTooltipText("Auto account");
            }
            return;
        }
        if (accountLabel != null) accountLabel.setVisibility(View.VISIBLE);
        if (accountDot != null) accountDot.setVisibility(View.VISIBLE);
        if (accountIcon != null) accountIcon.setVisibility(View.GONE);
        if (accountChip != null) accountChip.setPadding(dp(12), 0, dp(12), 0);
        String email = account == null ? null : account.optString("email", "");
        if (email == null || email.isEmpty()) {
            if (accountLabel != null) accountLabel.setText("Sign in");
            if (accountDot != null) accountDot.setBackground(circle(C_TEXT_3));
            if (accountChip != null) {
                accountChip.setContentDescription("Sign in to Mozilla account");
                accountChip.setTooltipText("Sign in");
            }
        } else {
            if (accountLabel != null) accountLabel.setText("Mozilla");
            if (accountDot != null) accountDot.setBackground(circle(C_ACCENT));
            if (accountChip != null) {
                accountChip.setContentDescription("Mozilla account, signed in");
                accountChip.setTooltipText("Mozilla account");
            }
        }
    }

    private void accountAction() {
        JSONObject account = AccountVault.load(this);
        if (account == null || account.optString("email", "").isEmpty()) {
            startActivityForResult(new Intent(this, SignInActivity.class), SIGN_IN_REQUEST);
        } else if (AccountVault.isBucketAccount(account)) {
            String accountId = account.optString("accountId", "");
            showAccountDialog(
                "Auto account",
                "A shared account is assigned to this device. Replace it if it stops working.",
                new AccountDialogAction("Replace account", ACCOUNT_DIALOG_PRIMARY,
                    () -> replaceBucketAccount(accountId)),
                new AccountDialogAction("Use my Mozilla account", ACCOUNT_DIALOG_SECONDARY, () -> {
                    Intent signIn = new Intent(this, SignInActivity.class);
                    signIn.putExtra(SignInActivity.EXTRA_FORCE_LOGIN, true);
                    startActivityForResult(signIn, SIGN_IN_REQUEST);
                }),
                new AccountDialogAction("Sign out", ACCOUNT_DIALOG_DANGER, this::signOutAccount));
        } else {
            String email = account.optString("email", "Mozilla account");
            showAccountDialog(
                "Mozilla account",
                email,
                new AccountDialogAction("Sign in on a TV", ACCOUNT_DIALOG_PRIMARY,
                    () -> startActivity(new Intent(MainActivity.this, TvPairScanActivity.class))),
                new AccountDialogAction("Sign out", ACCOUNT_DIALOG_DANGER, this::signOutAccount),
                new AccountDialogAction("Cancel", ACCOUNT_DIALOG_TERTIARY, null));
        }
    }

    private void signOutAccount() {
        AccountVault.clearAccount(this);
        updateAccount();
        if (FoxholeVpnService.connected || FoxholeVpnService.starting) {
            startService(new Intent(this, FoxholeVpnService.class).setAction(FoxholeVpnService.ACTION_DISCONNECT));
        }
    }

    private TextView dialogButton(String label, int normalFill, int normalBorder, int focusedFill,
                                  int focusedBorder, int normalText, int focusedText, boolean bold) {
        TextView button = text(label, 14);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(bold ? uiBoldTypeface : uiMediumTypeface);
        button.setTextColor(new android.content.res.ColorStateList(
            new int[][] {
                new int[] {android.R.attr.state_focused},
                new int[] {android.R.attr.state_pressed},
                new int[] {}
            },
            new int[] {focusedText, focusedText, normalText}));
        button.setFocusable(true);
        button.setClickable(true);
        button.setMinHeight(dp(48));
        button.setPadding(dp(16), dp(12), dp(16), dp(12));
        button.setBackground(focusBackground(normalFill, normalBorder, focusedFill, focusedBorder, 8));
        return button;
    }

    private void showAccountUnavailableDialog(String errorCode, Runnable retryAction, boolean connectAfterLogin) {
        boolean atCapacity = AccountBucketClient.ERROR_POOL_AT_CAPACITY.equals(errorCode);
        String title = atCapacity ? "Shared accounts are at capacity" : "No shared account available";
        String message = atCapacity
            ? "All shared accounts are at their device limit right now. Try again later, or sign in with your own Mozilla account instead."
            : "No healthy shared accounts are available right now. Try again later, or sign in with your own Mozilla account instead.";
        showAccountDialog(
            title,
            message,
            new AccountDialogAction("Sign in with my Mozilla account", ACCOUNT_DIALOG_PRIMARY, () -> {
                if (connectAfterLogin) pendingConnect = true;
                Intent signInIntent = new Intent(this, SignInActivity.class);
                signInIntent.putExtra(SignInActivity.EXTRA_FORCE_LOGIN, true);
                startActivityForResult(signInIntent, SIGN_IN_REQUEST);
            }),
            new AccountDialogAction("Try again", ACCOUNT_DIALOG_SECONDARY, retryAction),
            new AccountDialogAction("Not now", ACCOUNT_DIALOG_TERTIARY, null));
    }

    private TextView accountDialogButton(String label, int style) {
        switch (style) {
            case ACCOUNT_DIALOG_PRIMARY:
                return dialogButton(label,
                    C_ACCENT, C_ACCENT, C_ACCENT_PRESS, C_ACCENT_PRESS, C_ON_ACCENT, C_ON_ACCENT, true);
            case ACCOUNT_DIALOG_SECONDARY:
                return dialogButton(label,
                    C_SURFACE_2, C_BORDER, C_SURFACE, C_ACCENT, C_TEXT, C_TEXT, true);
            case ACCOUNT_DIALOG_DANGER:
                return dialogButton(label,
                    C_SURFACE_2, C_BORDER, C_SURFACE, C_DANGER, C_DANGER, C_DANGER, true);
            default:
                return dialogButton(label,
                    C_SURFACE, C_SURFACE, C_SURFACE_2, C_BORDER, C_TEXT_2, C_TEXT, false);
        }
    }

    private void showAccountDialog(String title, String message, AccountDialogAction... actions) {
        if (isFinishing() || isDestroyed()) return;
        if (accountDialog != null && accountDialog.isShowing()) return;

        LinearLayout panel = column();
        panel.setPadding(dp(20), dp(20), dp(20), dp(18));
        panel.setBackground(shape(C_SURFACE, C_BORDER, 16));

        LinearLayout header = row();
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_account);
        icon.setColorFilter(C_ACCENT);
        icon.setPadding(dp(9), dp(9), dp(9), dp(9));
        icon.setBackground(shape(C_SURFACE_2, C_BORDER, 8));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(icon, size(40, 40));
        TextView heading = text(title, 18);
        heading.setTypeface(uiBoldTypeface);
        heading.setLetterSpacing(-0.01f);
        heading.setLineSpacing(dp(1), 1f);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0, -2, 1);
        headingParams.leftMargin = dp(12);
        header.addView(heading, headingParams);
        panel.addView(header);

        TextView body = text(message, 14);
        body.setTextColor(C_TEXT_2);
        body.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-1, -2);
        bodyParams.topMargin = dp(12);
        panel.addView(body, bodyParams);

        boolean first = true;
        for (AccountDialogAction action : actions) {
            TextView button = accountDialogButton(action.label, action.style);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(first ? 18 : (action.style == ACCOUNT_DIALOG_TERTIARY ? 6 : 10));
            button.setOnClickListener(v -> {
                dismissAccountDialog();
                if (action.action != null) action.action.run();
            });
            panel.addView(button, params);
            first = false;
        }

        TextView version = text("foxray  v" + AppUpdater.installedVersion(this), 11);
        version.setTextColor(C_TEXT_3);
        version.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams versionParams = new LinearLayout.LayoutParams(-1, -2);
        versionParams.topMargin = dp(14);
        panel.addView(version, versionParams);

        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setCancelable(true);
        dialog.setOnDismissListener(d -> accountDialog = null);
        accountDialog = dialog;
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.72f);
        }
        dialog.show();
        if (window != null) {
            int width = Math.min(dp(420),
                Math.max(dp(240), getResources().getDisplayMetrics().widthPixels - dp(40)));
            window.setLayout(width, android.view.WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
    }

    private void dismissAccountDialog() {
        if (accountDialog != null) accountDialog.dismiss();
    }

    private void replaceBucketAccount(String currentAccountId) {
        if (claimingAccount || !AccountBucketClient.isConfigured(this)) return;
        claimingAccount = true;
        Toast.makeText(this, "Requesting a new account…", Toast.LENGTH_SHORT).show();
        worker.execute(() -> {
            AccountBucketClient.Result result = AccountBucketClient.claimAccount(this, "user_refresh", currentAccountId);
            runOnUiThread(() -> {
                claimingAccount = false;
                if (isFinishing() || isDestroyed()) return;
                updateAccount();
                if (result.ok) {
                    Toast.makeText(this, "Account updated.", Toast.LENGTH_SHORT).show();
                } else if (AccountBucketClient.isPoolUnavailable(result)) {
                    showAccountUnavailableDialog(result.errorCode, () -> replaceBucketAccount(currentAccountId), false);
                } else {
                    Toast.makeText(this, result.message != null ? result.message : "Could not get a new account.", Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void onConnect() {
        if (FoxholeVpnService.disconnecting || "Disconnecting".equals(connectionState) || claimingAccount) return;
        if (FoxholeVpnService.connected || FoxholeVpnService.starting || "Connecting".equals(connectionState)) {
            startService(new Intent(this, FoxholeVpnService.class).setAction(FoxholeVpnService.ACTION_DISCONNECT));
            setConnectionHeader("Disconnecting", null, false);
            syncLocationSelection();
            return;
        }
        if (AccountVault.load(this) == null) {
            if (AccountBucketClient.isConfigured(this)) {
                adManager.ensureRewardedOrShow(this, this::claimAndConnect);
                return;
            }
            pendingConnect = true;
            startActivityForResult(new Intent(this, SignInActivity.class), SIGN_IN_REQUEST);
            return;
        }
        adManager.ensureRewardedOrShow(this, this::requestVpnPermission);
    }

    private void claimAndConnect() {
        if (claimingAccount) return;
        claimingAccount = true;
        setConnectionHeader("Connecting", null, false);
        syncLocationSelection();
        worker.execute(() -> {
            AccountBucketClient.Result claimed = AccountBucketClient.claimAccount(this, "first_connect", null);
            runOnUiThread(() -> {
                claimingAccount = false;
                if (isFinishing() || isDestroyed()) return;
                updateAccount();
                if (claimed.ok) {
                    requestVpnPermission();
                } else {
                    setConnectionHeader("Disconnected", null, false);
                    syncLocationSelection();
                    if (AccountBucketClient.isPoolUnavailable(claimed)) {
                        showAccountUnavailableDialog(claimed.errorCode, this::claimAndConnect, true);
                    } else {
                        String msg = claimed.message != null && !claimed.message.isEmpty()
                            ? claimed.message : "No account available. Sign in with Mozilla.";
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                    }
                }
            });
        });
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
        String pendingPoolError = FoxholeVpnService.takePendingPoolErrorCode();
        if (pendingPoolError != null && !pendingConnect) {
            showAccountUnavailableDialog(pendingPoolError, this::onConnect, true);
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
        addSectionLabel("RECOMMENDED", 4);
        addRow(null);
        if (!regions.isEmpty()) addSectionLabel("ALL LOCATIONS", 14);
        for (Region region : regions) addRow(region);
        updateLocationValue();
        syncLocationSelection();
        if (locationDialog != null && locationDialog.isShowing()) scrollLocationToSelected();
    }

    private void addSectionLabel(String label, int topDp) {
        TextView view = micro(label);
        view.setPadding(dp(4), dp(topDp), 0, dp(2));
        list.addView(view, size(-1, -2));
    }

    private void scrollLocationToSelected() {
        if (locationScroll == null || list == null) return;
        locationScroll.post(() -> {
            if (locationScroll == null || list == null) return;
            for (int i = 0; i < list.getChildCount(); i++) {
                View child = list.getChildAt(i);
                CharSequence description = child.getContentDescription();
                if (description != null && description.toString().endsWith(", selected")) {
                    boolean fastest = description.toString().startsWith("Fastest");
                    locationScroll.smoothScrollTo(0, fastest ? 0 : Math.max(0, child.getTop() - dp(12)));
                    break;
                }
            }
        });
    }

    private void updateLocationValue() {
        if (locationValue == null) return;
        String name = "Fastest";
        if (selected != null) {
            for (Region region : regions) {
                if (region.code.equals(selected)) {
                    name = region.name;
                    break;
                }
            }
        }
        locationValue.setText(name);
        if (locationRow != null) {
            locationRow.setContentDescription("Location: " + name + ". Tap to change.");
        }
    }

    private boolean canSelectLocation() {
        return !FoxholeVpnService.connected && !FoxholeVpnService.starting
            && !"Connecting".equals(connectionState) && !"Disconnecting".equals(connectionState);
    }

    private void syncLocationSelection() {
        boolean enabled = canSelectLocation();
        if (locationNotice != null) {
            if (enabled) {
                locationNotice.setVisibility(View.GONE);
            } else {
                boolean connected = FoxholeVpnService.connected || "Connected".equals(connectionState);
                locationNotice.setText(connected ? "Disconnect to change location" : "Wait for the connection to finish");
                locationNotice.setVisibility(View.VISIBLE);
            }
        }
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if ("location-row".equals(child.getTag())) {
                child.setEnabled(enabled);
                child.setFocusable(enabled);
                child.setAlpha(enabled ? 1f : 0.55f);
            }
        }
        updateLocationValue();
    }

    private void addRow(Region region) {
        LinearLayout item = row();
        item.setPadding(dp(12), dp(8), dp(12), dp(8));
        item.setMinimumHeight(dp(region == null ? 64 : 56));
        boolean active = region == null ? selected == null : region.code.equals(selected);
        item.setBackground(focusBackground(active ? C_SURFACE_2 : C_SURFACE,
            active ? 0xff35402c : C_BORDER, C_SURFACE_2, C_ACCENT, 8));
        item.setFocusable(true);
        item.setTag("location-row");
        StringBuilder description = new StringBuilder(region == null ? "Fastest" : region.name);
        if (region != null && region.paid) description.append(", premium");
        if (active) description.append(", selected");
        item.setContentDescription(description.toString());
        if (region == null) {
            ImageView fast = iconView(R.drawable.ic_fast, C_ACCENT, 7);
            fast.setBackground(shape(C_SURFACE_2, C_BORDER, 8));
            fast.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(fast, size(32, 32));
        } else {
            ImageView flag = new ImageView(this);
            try (java.io.InputStream in = getAssets().open("flags/" + region.code.toLowerCase(Locale.ROOT) + "@2x.png")) {
                flag.setImageDrawable(android.graphics.drawable.Drawable.createFromStream(in, null));
            } catch (java.io.IOException ignored) { flag.setImageResource(android.R.drawable.ic_menu_mylocation); }
            flag.setScaleType(ImageView.ScaleType.FIT_CENTER);
            flag.setPadding(dp(2), dp(2), dp(2), dp(2));
            flag.setBackground(shape(C_SURFACE_2, C_BORDER, 999));
            flag.setClipToOutline(true);
            flag.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(flag, size(32, 32));
        }
        LinearLayout nameBlock = column();
        TextView name = text(region == null ? "Fastest" : region.name, 15);
        name.setTypeface(uiMediumTypeface);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        nameBlock.addView(name, size(-1, -2));
        if (region == null) {
            TextView reason = text("Auto-selects the fastest server", 12);
            reason.setTextColor(C_TEXT_3);
            LinearLayout.LayoutParams reasonParams = size(-1, -2);
            reasonParams.topMargin = dp(1);
            nameBlock.addView(reason, reasonParams);
        }
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, -2, 1);
        nameParams.leftMargin = dp(12);
        item.addView(nameBlock, nameParams);
        if (region != null && region.paid) {
            TextView badge = text("PRO", 9);
            badge.setTypeface(uiBoldTypeface);
            badge.setLetterSpacing(0.08f);
            badge.setTextColor(C_ACCENT);
            badge.setPadding(dp(5), dp(2), dp(5), dp(2));
            badge.setBackground(shape(0x1ac6ff7a, 0x59c6ff7a, 4));
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-2, -2);
            badgeParams.leftMargin = dp(8);
            item.addView(badge, badgeParams);
        }
        if (active) {
            ImageView check = iconView(R.drawable.ic_check, C_ACCENT, 0);
            check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams checkParams = size(20, 20);
            checkParams.leftMargin = dp(8);
            item.addView(check, checkParams);
        }
        item.setOnClickListener(v -> {
            if (!canSelectLocation()) return;
            selected = region == null ? null : region.code;
            String chosenName = region == null ? "Fastest location" : region.name;
            render();
            dismissLocationSheet();
            Toast.makeText(MainActivity.this, "Connecting via " + chosenName, Toast.LENGTH_SHORT).show();
            onConnect();
        });
        LinearLayout.LayoutParams itemParams = size(-1, -2);
        itemParams.topMargin = dp(8);
        list.addView(item, itemParams);
    }

    private void buildLocationSheet() {
        LinearLayout sheet = column();
        sheet.setPadding(dp(20), dp(10), dp(20), dp(24));
        GradientDrawable background = new GradientDrawable();
        background.setColor(C_SURFACE);
        background.setCornerRadii(new float[]{dp(20), dp(20), dp(20), dp(20), 0, 0, 0, 0});
        background.setStroke(dp(1), C_BORDER);
        sheet.setBackground(background);
        sheet.setClickable(true);
        locationSheetView = sheet;
        final int sheetBottom = dp(24);
        ViewCompat.setOnApplyWindowInsetsListener(sheet, (view, windowInsets) -> {
            Insets safe = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars());
            view.setPadding(dp(20), dp(10), dp(20), sheetBottom + safe.bottom);
            return windowInsets;
        });

        View handle = new View(this);
        handle.setBackground(shape(0xff2d352f, 0xff2d352f, 999));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(36), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(14);
        sheet.addView(handle, handleParams);

        LinearLayout header = row();
        TextView title = text("Location", 18);
        title.setTypeface(uiBoldTypeface);
        title.setLetterSpacing(-0.01f);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));

        ImageView closeButton = iconView(R.drawable.ic_close, C_TEXT_2, 14);
        closeButton.setContentDescription("Close locations");
        closeButton.setFocusable(true);
        closeButton.setBackground(focusBackground(Color.TRANSPARENT, Color.TRANSPARENT, C_SURFACE_2, C_ACCENT, 8));
        closeButton.setOnClickListener(v -> dismissLocationSheet());
        header.addView(closeButton, size(44, 44));
        sheet.addView(header);

        locationNotice = text("Disconnect to change location", 12);
        locationNotice.setTextColor(C_TEXT_3);
        locationNotice.setVisibility(View.GONE);
        LinearLayout.LayoutParams noticeParams = new LinearLayout.LayoutParams(-1, -2);
        noticeParams.topMargin = dp(8);
        noticeParams.leftMargin = dp(4);
        sheet.addView(locationNotice, noticeParams);

        locationScroll = new ScrollView(this);
        locationScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        locationScroll.setVerticalScrollBarEnabled(false);
        locationScroll.setHorizontalScrollBarEnabled(false);
        locationScroll.setClipToPadding(false);
        list = column();
        locationScroll.addView(list);
        int listHeight = Math.min(dp(430), (int) (getResources().getDisplayMetrics().heightPixels * 0.56f));
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(-1, listHeight);
        listParams.topMargin = dp(8);
        sheet.addView(locationScroll, listParams);

        FrameLayout container = new FrameLayout(this) {
            private float downX, downY;
            private boolean dragging, eligible;
            private VelocityTracker tracker;

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    if (tracker != null) tracker.recycle();
                    tracker = VelocityTracker.obtain();
                    tracker.addMovement(event);
                    downX = event.getRawX();
                    downY = event.getRawY();
                    dragging = false;
                    sheet.animate().cancel();
                    int[] sheetPos = new int[2];
                    sheet.getLocationOnScreen(sheetPos);
                    boolean insideSheet = downX >= sheetPos[0] && downX <= sheetPos[0] + sheet.getWidth()
                        && downY >= sheetPos[1] && downY <= sheetPos[1] + sheet.getHeight();
                    boolean insideList = false;
                    if (insideSheet && locationScroll != null) {
                        int[] listPos = new int[2];
                        locationScroll.getLocationOnScreen(listPos);
                        insideList = downX >= listPos[0] && downX <= listPos[0] + locationScroll.getWidth()
                            && downY >= listPos[1] && downY <= listPos[1] + locationScroll.getHeight();
                    }
                    eligible = insideSheet && (!insideList
                        || (locationScroll != null && !locationScroll.canScrollVertically(-1)));
                    if (!insideSheet) return super.dispatchTouchEvent(event);
                } else {
                    if (tracker != null) tracker.addMovement(event);
                    if (action == MotionEvent.ACTION_MOVE && eligible) {
                        float dy = event.getRawY() - downY;
                        float dx = Math.abs(event.getRawX() - downX);
                        if (!dragging && dy > dp(10) && dy > dx) {
                            dragging = true;
                            MotionEvent cancel = MotionEvent.obtain(event);
                            cancel.setAction(MotionEvent.ACTION_CANCEL);
                            super.dispatchTouchEvent(cancel);
                            cancel.recycle();
                        }
                        if (dragging) {
                            float offset = Math.max(0f, dy);
                            sheet.setTranslationY(offset);
                            float max = Math.max(1f, sheet.getHeight());
                            sheet.setAlpha(Math.max(0.55f, 1f - offset / (max * 1.3f)));
                            return true;
                        }
                    } else if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && dragging) {
                        if (tracker != null) tracker.computeCurrentVelocity(1000);
                        float offset = sheet.getTranslationY();
                        float velocity = tracker != null ? tracker.getYVelocity() : 0f;
                        dragging = false;
                        boolean dismiss = action == MotionEvent.ACTION_UP
                            && (offset > dp(110) || velocity > dp(900));
                        if (tracker != null) {
                            tracker.recycle();
                            tracker = null;
                        }
                        if (dismiss) {
                            dismissLocationSheet();
                        } else {
                            sheet.animate().translationY(0f).alpha(1f).setDuration(180)
                                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                        }
                        return true;
                    }
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        if (tracker != null) {
                            tracker.recycle();
                            tracker = null;
                        }
                    }
                }
                return super.dispatchTouchEvent(event);
            }
        };
        container.setBackgroundColor(Color.TRANSPARENT);
        container.setOnClickListener(v -> dismissLocationSheet());
        FrameLayout.LayoutParams sheetLayout = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        container.addView(sheet, sheetLayout);

        locationDialog = new android.app.Dialog(this);
        locationDialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        locationDialog.setContentView(container);
        locationDialog.setCanceledOnTouchOutside(false);
        locationDialog.setCancelable(true);
        locationDialog.setOnDismissListener(d -> {
            if (locationSheetView != null) {
                locationSheetView.setTranslationY(0f);
                locationSheetView.setAlpha(1f);
            }
        });
    }

    private void showLocationSheet() {
        if (isFinishing() || isDestroyed()) return;
        if (locationDialog == null) buildLocationSheet();
        if (locationDialog == null || locationDialog.isShowing()) return;
        if (locationSheetView != null) {
            locationSheetView.setTranslationY(0f);
            locationSheetView.setAlpha(1f);
        }
        render();
        locationDialog.show();
        android.view.Window window = locationDialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.62f);
            window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.MATCH_PARENT);
            window.setGravity(Gravity.BOTTOM);
            window.setWindowAnimations(R.style.BottomSheetAnimation);
        }
        scrollLocationToSelected();
    }

    private void dismissLocationSheet() {
        if (locationDialog != null && locationDialog.isShowing()) locationDialog.dismiss();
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
    }

    private void load() {
        if (busy) return;
        long request = NEXT_REGION_REFRESH.incrementAndGet();
        regionRefreshId = request;
        NativeCore.beginRegionRefresh(request);
        busy = true;
        worker.execute(() -> {
            List<Region> found = decodeRegions(NativeCore.regions(request));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || request != regionRefreshId) return;
                NativeCore.cancelRegionRefresh(request);
                regionRefreshId = 0;
                busy = false;
                if (!found.isEmpty()) {
                    regions.clear();
                    regions.addAll(found);
                    render();
                } else if (regions.isEmpty()) {
                    Toast.makeText(this, "Could not load VPN locations", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    @Override protected void onDestroy() {
        if (connectPulse != null) connectPulse.cancel();
        if (ipRefreshAnimation != null) ipRefreshAnimation.cancel();
        if (activeDownload != null) activeDownload.cancel();
        NativeCore.cancelRegionRefresh(regionRefreshId);
        if (adManager != null) adManager.destroy();
        activeDownload = null;
        updateWorker.shutdownNow();
        worker.shutdownNow();
        usageWorker.shutdownNow();
        super.onDestroy();
    }
}
