package org.foxholers.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AppRoutingActivity extends Activity {
    private static final String STORE = "vpn_routing";
    private static final String KEY_SPLIT = "only_selected_apps";
    private static final String KEY_APPS = "selected_apps";
    private static final String KEY_DOMAIN_RULES = "domain_rules";
    private static final int APP_PREVIEW_COUNT = 12;
    private final Set<String> selectedPackages = new HashSet<>();
    private final List<String> domainRules = new ArrayList<>();
    private Ui.Toggle splitSwitch;
    private TextView modeNote;
    private TextView appCount;
    private LinearLayout appList;
    private EditText appSearch;
    private final List<AppInfo> allApps = new ArrayList<>();
    private boolean appsLoaded;
    private boolean appsShowAll;
    private String appQuery = "";
    private int appRenderGeneration;
    private LinearLayout ruleList;
    private android.app.Dialog ruleDialog;
    private final ExecutorService appLoader = Executors.newSingleThreadExecutor();

    private static final class AppInfo {
        final String packageName;
        final String label;
        final android.graphics.drawable.Drawable icon;

        AppInfo(String packageName, String label, android.graphics.drawable.Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.theme(this);

        SharedPreferences prefs = getSharedPreferences(STORE, MODE_PRIVATE);
        selectedPackages.addAll(prefs.getStringSet(KEY_APPS, Collections.emptySet()));
        String savedRules = prefs.getString(KEY_DOMAIN_RULES, "");
        for (String line : savedRules.split("\\R")) if (!line.trim().isEmpty()) domainRules.add(line.trim());

        LinearLayout page = Ui.column(this);
        page.setBackgroundColor(Ui.BG);

        LinearLayout header = Ui.row(this);
        header.setPadding(dp(20), dp(8), dp(20), dp(8));
        header.setBackgroundColor(Ui.BG);
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_back);
        back.setColorFilter(Ui.TEXT);
        back.setPadding(dp(12), dp(12), dp(12), dp(12));
        back.setBackground(Ui.focusBackground(this, Ui.SURFACE, Ui.BORDER, Ui.SURFACE_2, Ui.ACCENT, 8));
        back.setFocusable(true);
        back.setClickable(true);
        back.setContentDescription("Back to Foxray");
        back.setTooltipText("Back");
        back.setOnClickListener(v -> finish());
        header.addView(back, Ui.size(this, 48, 48));

        LinearLayout titles = Ui.column(this);
        TextView title = Ui.text(this, "Settings", 20, Ui.sansBold(this), Ui.TEXT);
        title.setLetterSpacing(-0.01f);
        titles.addView(title);
        TextView subtitle = Ui.text(this, "Routing, shield and rules", 12, Ui.sans(this), Ui.TEXT_3);
        titles.addView(subtitle);
        LinearLayout.LayoutParams titlesParams = new LinearLayout.LayoutParams(0, -2, 1);
        titlesParams.leftMargin = dp(12);
        header.addView(titles, titlesParams);
        page.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout content = Ui.column(this);
        content.setPadding(dp(20), dp(8), dp(20), dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        content.addView(sectionLabel("ROUTING MODE"), sectionParams(false));
        LinearLayout modeCard = cardContainer();
        splitSwitch = new Ui.Toggle(this);
        splitSwitch.setContentDescription("Only selected apps");
        splitSwitch.setChecked(prefs.getBoolean(KEY_SPLIT, false));
        modeNote = addSettingRow(modeCard, "Only selected apps", "", splitSwitch);
        updateModeNote();
        splitSwitch.setOnCheckedChangeListener((button, checked) -> updateModeNote());
        content.addView(modeCard, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout appsHeader = Ui.row(this);
        appsHeader.addView(sectionLabel("APPS"), new LinearLayout.LayoutParams(0, -2, 1));
        appCount = Ui.micro(this, "");
        appCount.setGravity(Gravity.END);
        appsHeader.addView(appCount, Ui.size(this, -2, -2));
        content.addView(appsHeader, sectionParams(true));
        LinearLayout appCard = cardContainer();
        appSearch = new EditText(this);
        appSearch.setHint("Search apps");
        appSearch.setHintTextColor(Ui.TEXT_3);
        appSearch.setTextColor(Ui.TEXT);
        appSearch.setTextSize(15);
        appSearch.setSingleLine(true);
        appSearch.setTypeface(Ui.sans(this));
        appSearch.setBackground(Ui.shape(this, Ui.SURFACE_2, Ui.BORDER, 8));
        appSearch.setPadding(dp(12), 0, dp(12), 0);
        appSearch.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        appSearch.setCompoundDrawablePadding(dp(10));
        appSearch.setCompoundDrawableTintList(ColorStateList.valueOf(Ui.TEXT_3));
        appSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        appSearch.setInputType(InputType.TYPE_CLASS_TEXT);
        appSearch.setContentDescription("Search apps by name");
        appSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                appQuery = s == null ? "" : s.toString();
                appsShowAll = false;
                renderApps();
            }
        });
        LinearLayout searchWrap = Ui.column(this);
        searchWrap.setPadding(dp(12), dp(12), dp(12), dp(10));
        searchWrap.addView(appSearch, Ui.size(this, -1, 46));
        appCard.addView(searchWrap, Ui.size(this, -1, -2));
        appCard.addView(Ui.divider(this), Ui.size(this, -1, 1));
        appList = Ui.column(this);
        appCard.addView(appList, Ui.size(this, -1, -2));
        content.addView(appCard, new LinearLayout.LayoutParams(-1, -2));
        updateAppCount();

        content.addView(sectionLabel("ROUTING RULES"), sectionParams(true));
        LinearLayout ruleCard = cardContainer();
        ruleList = Ui.column(this);
        ruleCard.addView(ruleList, Ui.size(this, -1, -2));
        ruleCard.addView(Ui.divider(this), Ui.size(this, -1, 1));
        LinearLayout ruleFooter = Ui.column(this);
        ruleFooter.setPadding(dp(12), dp(12), dp(12), dp(12));
        TextView addRule = secondaryButton("Add rule", 14, 44);
        addRule.setOnClickListener(v -> showRuleDialog(-1));
        ruleFooter.addView(addRule, Ui.size(this, -1, 44));
        ruleCard.addView(ruleFooter, Ui.size(this, -1, -2));
        content.addView(ruleCard, new LinearLayout.LayoutParams(-1, -2));
        renderRules();

        content.addView(sectionLabel("SHIELD"), sectionParams(true));
        LinearLayout shieldCard = cardContainer();
        addShieldToggle(shieldCard, "Block ads and trackers", "Filter known ad and tracker domains.", "shield list ads");
        shieldCard.addView(Ui.divider(this), Ui.size(this, -1, 1));
        addShieldToggle(shieldCard, "Block malicious domains", "Block known malware and phishing domains.", "shield list malware");
        content.addView(shieldCard, new LinearLayout.LayoutParams(-1, -2));
        TextView shieldNote = Ui.text(this, "Shield lists download securely when you connect.", 12, Ui.sans(this), Ui.TEXT_3);
        LinearLayout.LayoutParams shieldNoteParams = new LinearLayout.LayoutParams(-1, -2);
        shieldNoteParams.topMargin = dp(8);
        shieldNoteParams.leftMargin = dp(2);
        content.addView(shieldNote, shieldNoteParams);

        content.addView(sectionLabel("KILL SWITCH"), sectionParams(true));
        LinearLayout killCard = card(16);
        TextView killNote = Ui.text(this,
            "In Android VPN settings, open Foxray and enable Always-on VPN and Block connections without VPN. This also blocks apps excluded by split tunneling.",
            13, Ui.sans(this), Ui.TEXT_2);
        killNote.setLineSpacing(dp(3), 1f);
        killCard.addView(killNote, Ui.size(this, -1, -2));
        TextView vpnSettings = secondaryButton("Open Android VPN settings", 14, 48);
        vpnSettings.setOnClickListener(v -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_VPN_SETTINGS));
            } catch (android.content.ActivityNotFoundException ignored) {
                android.widget.Toast.makeText(this, "VPN settings are not available on this device.", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams vpnSettingsParams = Ui.size(this, -1, 48);
        vpnSettingsParams.topMargin = dp(14);
        killCard.addView(vpnSettings, vpnSettingsParams);
        content.addView(killCard, new LinearLayout.LayoutParams(-1, -2));

        TextView footerNote = Ui.text(this, "Changes apply the next time you connect.", 12, Ui.sans(this), Ui.TEXT_3);
        footerNote.setPadding(dp(2), dp(14), 0, 0);
        content.addView(footerNote, Ui.size(this, -1, -2));

        page.addView(Ui.divider(this), new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout actions = Ui.row(this);
        actions.setPadding(dp(20), dp(10), dp(20), dp(12));
        actions.setBackgroundColor(Ui.BG);
        TextView cancel = actionButton("Cancel", false);
        cancel.setOnClickListener(v -> finish());
        actions.addView(cancel, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView save = actionButton("Save", true);
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        saveParams.leftMargin = dp(12);
        save.setOnClickListener(v -> saveSettings());
        actions.addView(save, saveParams);
        page.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        if (screenWidthDp > 760) {
            FrameLayout host = new FrameLayout(this);
            host.setBackgroundColor(Ui.BG);
            host.addView(page, new FrameLayout.LayoutParams(dp(760), -1, Gravity.CENTER));
            SafeContent.set(this, host);
        } else {
            SafeContent.set(this, page);
        }
        splitSwitch.requestFocus();
        loadApps();
    }

    @Override protected void onDestroy() {
        if (ruleDialog != null && ruleDialog.isShowing()) ruleDialog.dismiss();
        appLoader.shutdownNow();
        super.onDestroy();
    }

    private TextView sectionLabel(String label) {
        return Ui.micro(this, label);
    }

    private LinearLayout.LayoutParams sectionParams(boolean topGap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topGap ? 24 : 0);
        params.bottomMargin = dp(8);
        return params;
    }

    private LinearLayout card(int paddingDp) {
        LinearLayout view = Ui.column(this);
        view.setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp));
        view.setBackground(Ui.shape(this, Ui.SURFACE, Ui.BORDER, 8));
        return view;
    }

    private LinearLayout cardContainer() {
        LinearLayout view = Ui.column(this);
        view.setBackground(Ui.shape(this, Ui.SURFACE, Ui.BORDER, 8));
        view.setClipToOutline(true);
        return view;
    }

    private TextView addSettingRow(LinearLayout container, String title, String subtitle, Ui.Toggle toggle) {
        LinearLayout row = Ui.row(this);
        row.setPadding(dp(16), dp(13), dp(8), dp(13));
        row.setFocusable(false);
        row.setBackground(Ui.focusBackground(this, Color.TRANSPARENT, Color.TRANSPARENT,
            Ui.SURFACE_2, Ui.ACCENT, 0));
        LinearLayout texts = Ui.column(this);
        texts.addView(Ui.text(this, title, 15, Ui.sansMedium(this), Ui.TEXT), Ui.size(this, -1, -2));
        TextView subtitleView = Ui.text(this, subtitle, 12, Ui.sans(this), Ui.TEXT_2);
        subtitleView.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(-1, -2);
        subtitleParams.topMargin = dp(2);
        texts.addView(subtitleView, subtitleParams);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams toggleParams = Ui.size(this, 48, 48);
        toggleParams.leftMargin = dp(8);
        row.addView(toggle, toggleParams);
        row.setOnClickListener(v -> toggle.performClick());
        container.addView(row, Ui.size(this, -1, -2));
        return subtitleView;
    }

    private void addShieldToggle(LinearLayout container, String label, String subtitle, String directive) {
        Ui.Toggle toggle = new Ui.Toggle(this);
        toggle.setContentDescription(label);
        toggle.setChecked(domainRules.contains(directive));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                if (!domainRules.contains(directive)) domainRules.add(directive);
            } else {
                domainRules.remove(directive);
            }
        });
        addSettingRow(container, label, subtitle, toggle);
    }

    private TextView actionButton(String label, boolean primary) {
        TextView button = Ui.text(this, label, 15,
            primary ? Ui.sansBold(this) : Ui.sansMedium(this), primary ? Ui.ON_ACCENT : Ui.TEXT);
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setClickable(true);
        button.setBackground(Ui.focusBackground(this,
            primary ? Ui.ACCENT : Ui.SURFACE,
            primary ? Ui.ACCENT : Ui.BORDER,
            primary ? Ui.ACCENT_PRESS : Ui.SURFACE_2,
            primary ? Ui.ACCENT : Ui.ACCENT, 8));
        return button;
    }

    private TextView secondaryButton(String label, float sp, int heightDp) {
        TextView button = Ui.text(this, label, sp, Ui.sansMedium(this), Ui.TEXT);
        button.setGravity(Gravity.CENTER);
        button.setFocusable(true);
        button.setClickable(true);
        button.setPadding(dp(14), 0, dp(14), 0);
        button.setBackground(Ui.focusBackground(this, Ui.SURFACE_2, Ui.BORDER, Ui.SURFACE, Ui.ACCENT, 8));
        return button;
    }

    private void loadApps() {
        appsLoaded = false;
        showAppStatus("Loading installed apps…");
        appLoader.execute(() -> {
            LinkedHashMap<String, AppInfo> unique = new LinkedHashMap<>();
            try {
                LauncherApps launcher = (LauncherApps) getSystemService(Context.LAUNCHER_APPS_SERVICE);
                UserHandle user = Process.myUserHandle();
                for (LauncherActivityInfo activity : launcher.getActivityList(null, user)) {
                    if (Thread.currentThread().isInterrupted()) return;
                    String packageName = activity.getApplicationInfo().packageName;
                    if (packageName.equals(getPackageName()) || unique.containsKey(packageName)) continue;
                    android.graphics.drawable.Drawable icon = null;
                    try { icon = activity.getIcon(0); } catch (RuntimeException ignored) {}
                    unique.put(packageName, new AppInfo(packageName, activity.getLabel().toString(), icon));
                }
            } catch (RuntimeException ignored) {}
            List<AppInfo> apps = new ArrayList<>(unique.values());
            apps.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                appsLoaded = true;
                allApps.clear();
                allApps.addAll(apps);
                renderApps();
            });
        });
    }

    private void showAppStatus(String message) {
        appRenderGeneration++;
        appList.removeAllViews();
        TextView status = Ui.text(this, message, 13, Ui.sans(this), Ui.TEXT_2);
        status.setPadding(dp(16), dp(16), dp(16), dp(16));
        appList.addView(status, Ui.size(this, -1, -2));
    }

    private void renderApps() {
        if (appList == null) return;
        if (!appsLoaded) {
            if (appQuery.isEmpty()) showAppStatus("Loading installed apps…");
            return;
        }
        if (allApps.isEmpty()) {
            showAppStatus("No launchable apps were found.");
            return;
        }
        String needle = appQuery.trim().toLowerCase(Locale.ROOT);
        List<AppInfo> filtered = new ArrayList<>();
        for (AppInfo app : allApps) {
            if (needle.isEmpty()
                || app.label.toLowerCase(Locale.ROOT).contains(needle)
                || app.packageName.toLowerCase(Locale.ROOT).contains(needle)) {
                filtered.add(app);
            }
        }
        if (filtered.isEmpty()) {
            showAppStatus("No apps match your search.");
            return;
        }
        int limit = appsShowAll ? filtered.size() : Math.min(filtered.size(), APP_PREVIEW_COUNT);
        List<AppInfo> visible = filtered.subList(0, limit);
        int generation = ++appRenderGeneration;
        appList.removeAllViews();
        appendAppRows(visible, 0, generation, filtered.size(), limit);
    }

    private void appendAppRows(List<AppInfo> apps, int offset, int generation, int totalMatches, int limit) {
        if (isFinishing() || isDestroyed() || generation != appRenderGeneration) return;
        int end = Math.min(offset + 8, apps.size());
        for (int i = offset; i < end; i++) addAppRow(apps.get(i));
        if (end < apps.size()) {
            appList.postOnAnimation(() -> appendAppRows(apps, end, generation, totalMatches, limit));
            return;
        }
        if (limit >= totalMatches) return;
        LinearLayout footer = Ui.row(this);
        footer.setPadding(dp(12), dp(10), dp(12), dp(12));
        TextView showAll = secondaryButton("Show all " + totalMatches + " apps", 13, 44);
        showAll.setContentDescription("Show all installed apps");
        showAll.setOnClickListener(v -> {
            appsShowAll = true;
            renderApps();
        });
        footer.addView(showAll, Ui.size(this, -1, 44));
        appList.addView(footer, Ui.size(this, -1, -2));
    }

    private void showRuleDialog(int index) {
        if (isFinishing() || isDestroyed()) return;
        if (ruleDialog != null && ruleDialog.isShowing()) return;

        LinearLayout panel = Ui.column(this);
        panel.setPadding(dp(20), dp(20), dp(20), dp(18));
        panel.setBackground(Ui.shape(this, Ui.SURFACE, Ui.BORDER, 16));

        TextView heading = Ui.text(this, index < 0 ? "Add routing rule" : "Edit routing rule", 18,
            Ui.sansBold(this), Ui.TEXT);
        heading.setLetterSpacing(-0.01f);
        panel.addView(heading);

        TextView domainLabel = Ui.micro(this, "DOMAIN OR IP");
        LinearLayout.LayoutParams domainLabelParams = new LinearLayout.LayoutParams(-1, -2);
        domainLabelParams.topMargin = dp(18);
        domainLabelParams.bottomMargin = dp(6);
        panel.addView(domainLabel, domainLabelParams);

        EditText domain = new EditText(this);
        domain.setSingleLine(true);
        domain.setHint("example.org or 192.0.2.0/24");
        domain.setHintTextColor(Ui.TEXT_3);
        domain.setTextColor(Ui.TEXT);
        domain.setTextSize(15);
        domain.setTypeface(Ui.sans(this));
        domain.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        domain.setImeOptions(EditorInfo.IME_ACTION_DONE);
        domain.setBackground(Ui.shape(this, Ui.SURFACE_2, Ui.BORDER, 8));
        domain.setPadding(dp(12), 0, dp(12), 0);
        panel.addView(domain, Ui.size(this, -1, 48));

        TextView actionLabel = Ui.micro(this, "ACTION");
        LinearLayout.LayoutParams actionLabelParams = new LinearLayout.LayoutParams(-1, -2);
        actionLabelParams.topMargin = dp(14);
        actionLabelParams.bottomMargin = dp(6);
        panel.addView(actionLabel, actionLabelParams);

        String[] labels = {"Use VPN", "Connect directly", "Block domain", "Bypass IP network", "Shield allow", "Shield block"};
        String[] rules = {"proxy vpn", "proxy direct", "proxy block", "tun direct", "shield allow", "shield block"};
        FrameLayout spinnerWrap = new FrameLayout(this);
        spinnerWrap.setBackground(Ui.shape(this, Ui.SURFACE_2, Ui.BORDER, 8));
        Spinner path = new Spinner(this);
        path.setBackgroundColor(Color.TRANSPARENT);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, 0, labels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = convertView instanceof TextView
                    ? (TextView) convertView
                    : Ui.text(AppRoutingActivity.this, "", 15, Ui.sans(AppRoutingActivity.this), Ui.TEXT);
                view.setText(getItem(position));
                view.setGravity(Gravity.CENTER_VERTICAL);
                view.setPadding(dp(12), 0, dp(40), 0);
                return view;
            }

            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView view = new TextView(AppRoutingActivity.this);
                view.setText(getItem(position));
                view.setTextSize(15);
                view.setTypeface(Ui.sans(AppRoutingActivity.this));
                view.setTextColor(Ui.TEXT);
                view.setPadding(dp(14), dp(12), dp(14), dp(12));
                return view;
            }
        };
        path.setAdapter(adapter);
        path.setDropDownVerticalOffset(dp(4));
        path.setPopupBackgroundDrawable(Ui.shape(this, Ui.SURFACE_2, Ui.BORDER, 8));
        spinnerWrap.addView(path, new FrameLayout.LayoutParams(-1, -1));
        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_down);
        chevron.setColorFilter(Ui.TEXT_3);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams chevronParams = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.END | Gravity.CENTER_VERTICAL);
        chevronParams.rightMargin = dp(12);
        spinnerWrap.addView(chevron, chevronParams);
        panel.addView(spinnerWrap, Ui.size(this, -1, 48));

        if (index >= 0) {
            String[] existing = domainRules.get(index).split("\\s+", 3);
            if (existing.length == 3) {
                domain.setText(existing[2]);
                for (int i = 0; i < rules.length; i++) {
                    if (rules[i].equals(existing[0] + " " + existing[1])) path.setSelection(i);
                }
            }
        }

        TextView error = Ui.text(this, "", 12, Ui.sans(this), Ui.DANGER);
        error.setVisibility(View.GONE);
        LinearLayout.LayoutParams errorParams = new LinearLayout.LayoutParams(-1, -2);
        errorParams.topMargin = dp(10);
        panel.addView(error, errorParams);

        LinearLayout buttons = Ui.row(this);
        TextView cancel = actionButton("Cancel", false);
        cancel.setOnClickListener(v -> { if (ruleDialog != null) ruleDialog.dismiss(); });
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView save = actionButton("Save", true);
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        saveParams.leftMargin = dp(10);
        buttons.addView(save, saveParams);
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(-1, -2);
        buttonsParams.topMargin = dp(18);
        panel.addView(buttons, buttonsParams);

        save.setOnClickListener(v -> {
            String value = domain.getText().toString().trim();
            int selected = path.getSelectedItemPosition();
            if (value.isEmpty() || value.matches(".*[\\s#].*")) {
                showRuleError(error, "Enter a domain or an IP network.");
                return;
            }
            if (selected == 3 && android.os.Build.VERSION.SDK_INT < 33) {
                showRuleError(error, "IP bypass requires Android 13 or later.");
                return;
            }
            String rule = rules[selected] + " " + value;
            List<String> candidate = new ArrayList<>(domainRules);
            if (index < 0) candidate.add(rule);
            else candidate.set(index, rule);
            String validation = NativeCore.validateRoutingRules(rulesText(candidate));
            if (!"OK".equals(validation)) {
                showRuleError(error, validation != null && validation.startsWith("ERR:")
                    ? validation.substring(4) : "Could not validate the routing rule.");
                return;
            }
            domainRules.clear();
            domainRules.addAll(candidate);
            renderRules();
            if (ruleDialog != null) ruleDialog.dismiss();
        });

        android.app.Dialog dialog = new android.app.Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setCancelable(true);
        dialog.setOnDismissListener(d -> ruleDialog = null);
        ruleDialog = dialog;
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.72f);
            window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            int width = Math.min(dp(420), Math.max(dp(240), getResources().getDisplayMetrics().widthPixels - dp(40)));
            window.setLayout(width, android.view.WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
    }

    private void showRuleError(TextView error, String message) {
        error.setText(message);
        error.setVisibility(View.VISIBLE);
    }

    private void renderRules() {
        if (ruleList == null) return;
        ruleList.removeAllViews();
        int visible = 0;
        for (int i = 0; i < domainRules.size(); i++) {
            final int index = i;
            String rule = domainRules.get(i);
            String[] fields = rule.split("\\s+");
            if (fields.length != 3 || ("shield".equals(fields[0]) && "list".equals(fields[1]))
                || ("tun".equals(fields[0]) && "kill-switch".equals(fields[1]))) continue;
            String action = fields[1];
            boolean shieldRule = "shield".equals(fields[0]);
            String label = shieldRule
                ? ("allow".equals(action) ? "ALLOW" : "SHIELD")
                : ("tun".equals(fields[0]) ? "BYPASS"
                    : "vpn".equals(action) ? "VPN" : "direct".equals(action) ? "DIRECT" : "BLOCK");
            if (visible > 0) ruleList.addView(Ui.divider(this), Ui.size(this, -1, 1));
            LinearLayout row = Ui.row(this);
            row.setPadding(dp(12), 0, dp(6), 0);
            row.setBackground(Ui.focusBackground(this, Color.TRANSPARENT, Color.TRANSPARENT,
                Ui.SURFACE_2, Ui.ACCENT, 0));
            row.setFocusable(true);
            row.setContentDescription("Edit " + fields[2] + " routing rule");

            TextView domainView = Ui.text(this, fields[2], 13, Ui.monoMedium(this), Ui.TEXT);
            domainView.setSingleLine(true);
            domainView.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(domainView, new LinearLayout.LayoutParams(0, -2, 1));

            boolean danger = "BLOCK".equals(label) || "SHIELD".equals(label);
            TextView kind = Ui.text(this, label, 10, Ui.sansBold(this), danger ? Ui.DANGER : Ui.ACCENT);
            kind.setLetterSpacing(0.08f);
            kind.setPadding(dp(7), dp(4), dp(7), dp(4));
            kind.setBackground(Ui.shape(this, Ui.SURFACE_2, Ui.BORDER, 4));
            LinearLayout.LayoutParams kindParams = new LinearLayout.LayoutParams(-2, -2);
            kindParams.leftMargin = dp(8);
            row.addView(kind, kindParams);

            FrameLayout remove = new FrameLayout(this);
            remove.setFocusable(true);
            remove.setClickable(true);
            remove.setContentDescription("Remove " + fields[2] + " routing rule");
            remove.setBackground(Ui.focusBackground(this, Color.TRANSPARENT, Color.TRANSPARENT,
                Ui.SURFACE_2, Ui.ACCENT, 8));
            ImageView removeIcon = new ImageView(this);
            removeIcon.setImageResource(R.drawable.ic_close);
            removeIcon.setColorFilter(Ui.TEXT_2);
            remove.addView(removeIcon, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
            removeIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            remove.setOnClickListener(v -> {
                if (index >= 0 && index < domainRules.size()) domainRules.remove(index);
                renderRules();
            });
            LinearLayout.LayoutParams removeParams = Ui.size(this, 40, 40);
            removeParams.leftMargin = dp(4);
            row.addView(remove, removeParams);

            row.setOnClickListener(v -> showRuleDialog(index));
            ruleList.addView(row, Ui.size(this, -1, 52));
            visible++;
        }
        if (visible == 0) {
            TextView empty = Ui.text(this, "No routing rules yet.", 13, Ui.sans(this), Ui.TEXT_2);
            empty.setPadding(dp(16), dp(16), dp(16), dp(16));
            ruleList.addView(empty, Ui.size(this, -1, -2));
        }
    }

    private void addAppRow(AppInfo app) {
        String packageName = app.packageName;
        LinearLayout row = Ui.row(this);
        row.setPadding(dp(12), 0, dp(8), 0);
        row.setFocusable(true);
        row.setBackground(Ui.focusBackground(this, Color.TRANSPARENT, Color.TRANSPARENT,
            Ui.SURFACE_2, Ui.ACCENT, 0));

        ImageView icon = new ImageView(this);
        if (app.icon != null) icon.setImageDrawable(app.icon);
        else icon.setImageResource(android.R.drawable.sym_def_app_icon);
        row.addView(icon, Ui.size(this, 36, 36));

        TextView label = Ui.text(this, app.label, 15, Ui.sans(this), Ui.TEXT);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, dp(46), 1);
        labelParams.leftMargin = dp(12);
        row.addView(label, labelParams);

        CheckBox check = new CheckBox(this);
        check.setButtonTintList(new ColorStateList(
            new int[][] { new int[] { android.R.attr.state_checked }, new int[] {} },
            new int[] { Ui.ACCENT, Ui.TEXT_3 }
        ));
        check.setChecked(selectedPackages.contains(packageName));
        check.setContentDescription("Use " + app.label + " with Foxray VPN");
        check.setOnCheckedChangeListener((button, checked) -> {
            if (checked) selectedPackages.add(packageName);
            else selectedPackages.remove(packageName);
            updateAppCount();
        });
        row.addView(check, Ui.size(this, 48, 48));
        row.setContentDescription(app.label);
        row.setOnClickListener(v -> check.setChecked(!check.isChecked()));
        appList.addView(row, Ui.size(this, -1, 58));
        appList.addView(Ui.divider(this), Ui.size(this, -1, 1));
    }

    private void saveSettings() {
        boolean split = splitSwitch.isChecked();
        if (split && selectedPackages.isEmpty()) {
            android.widget.Toast.makeText(this, "Select at least one app first.", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        String routingText = rulesText(domainRules);
        String validation;
        try { validation = NativeCore.validateRoutingRules(routingText); }
        catch (Throwable error) { validation = "ERR:Routing rules are unavailable."; }
        if (!"OK".equals(validation)) {
            String message = validation != null && validation.startsWith("ERR:")
                ? validation.substring(4) : "Could not validate routing rules.";
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Set<String> copy = new HashSet<>(selectedPackages);
        boolean saved = getSharedPreferences(STORE, MODE_PRIVATE).edit()
            .putBoolean(KEY_SPLIT, split)
            .putStringSet(KEY_APPS, copy)
            .putString(KEY_DOMAIN_RULES, routingText)
            .commit();
        if (!saved) {
            android.widget.Toast.makeText(this, "Could not save split tunneling settings.", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        setResult(RESULT_OK);
        finish();
    }

    private void updateAppCount() {
        if (appCount == null) return;
        appCount.setText(selectedPackages.size() + " SELECTED");
    }

    private void updateModeNote() {
        if (modeNote == null || splitSwitch == null) return;
        modeNote.setText(splitSwitch.isChecked()
            ? "On: checked apps use VPN; others bypass it."
            : "Off: all apps use VPN. Foxray stays outside.");
    }

    private static String rulesText(List<String> rules) {
        StringBuilder text = new StringBuilder();
        for (String rule : rules) {
            if (text.length() > 0) text.append('\n');
            text.append(rule);
        }
        return text.toString();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
