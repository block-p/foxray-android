package org.foxholers.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

public final class AppRoutingActivity extends Activity {
    private static final String STORE = "vpn_routing";
    private static final String KEY_SPLIT = "only_selected_apps";
    private static final String KEY_APPS = "selected_apps";
    private static final String KEY_DOMAIN_RULES = "domain_rules";
    private final Set<String> selectedPackages = new HashSet<>();
    private final List<String> domainRules = new ArrayList<>();
    private Switch splitSwitch;
    private TextView modeNote;
    private LinearLayout appList;
    private LinearLayout ruleList;
    private final java.util.concurrent.ExecutorService appLoader = java.util.concurrent.Executors.newSingleThreadExecutor();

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
        getWindow().setStatusBarColor(0xff101311);
        getWindow().setNavigationBarColor(0xff101311);

        SharedPreferences prefs = getSharedPreferences(STORE, MODE_PRIVATE);
        selectedPackages.addAll(prefs.getStringSet(KEY_APPS, Collections.emptySet()));
        String savedRules = prefs.getString(KEY_DOMAIN_RULES, "");
        for (String line : savedRules.split("\\R")) if (!line.trim().isEmpty()) domainRules.add(line.trim());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(14));
        root.setBackgroundColor(0xff101311);

        TextView title = text("Routing", 24);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);
        TextView description = text("Apps and domain traffic", 13);
        description.setTextColor(0xff929b94);
        LinearLayout.LayoutParams descriptionParams = size(-1, -2);
        descriptionParams.topMargin = dp(6);
        root.addView(description, descriptionParams);

        LinearLayout modeCard = card();
        splitSwitch = new Switch(this);
        splitSwitch.setText("Only selected apps");
        splitSwitch.setTextSize(14);
        splitSwitch.setChecked(prefs.getBoolean(KEY_SPLIT, false));
        styleSwitch(splitSwitch, splitSwitch.isChecked());
        modeCard.addView(splitSwitch, size(-1, 48));
        modeNote = text("", 12);
        modeNote.setTextColor(0xff929b94);
        LinearLayout.LayoutParams modeNoteParams = size(-1, -2);
        modeNoteParams.topMargin = dp(4);
        modeCard.addView(modeNote, modeNoteParams);
        updateModeNote();
        splitSwitch.setOnCheckedChangeListener((button, checked) -> {
            styleSwitch((Switch) button, checked);
            updateModeNote();
        });
        LinearLayout.LayoutParams modeParams = size(-1, -2);
        modeParams.topMargin = dp(16);
        root.addView(modeCard, modeParams);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(shape(0xff191d1a, 0xff2a332d, 14));
        scroll.setClipToOutline(true);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        appList = new LinearLayout(this);
        appList.setOrientation(LinearLayout.VERTICAL);
        appList.setPadding(dp(12), dp(10), dp(12), dp(12));
        scroll.addView(appList);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(-1, 0, 1);
        scrollParams.topMargin = dp(12);
        root.addView(scroll, scrollParams);
        buildSettingsSections();

        TextView note = text("Changes apply the next time you connect.", 12);
        note.setTextColor(0xff929b94);
        LinearLayout.LayoutParams footerParams = size(-1, -2);
        footerParams.topMargin = dp(10);
        root.addView(note, footerParams);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        Button cancel = actionButton("Cancel", false);
        cancel.setOnClickListener(v -> finish());
        actions.addView(cancel, size(110, 44));
        Button save = actionButton("Save", true);
        LinearLayout.LayoutParams saveParams = size(110, 44);
        saveParams.leftMargin = dp(10);
        actions.addView(save, saveParams);
        save.setOnClickListener(v -> saveSettings());
        LinearLayout.LayoutParams actionParams = size(-1, 52);
        actionParams.topMargin = dp(6);
        root.addView(actions, actionParams);

        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        if (screenWidthDp > 760) {
            FrameLayout host = new FrameLayout(this);
            host.setBackgroundColor(0xff101311);
            host.addView(root, new FrameLayout.LayoutParams(dp(760), -1, Gravity.CENTER));
            SafeContent.set(this, host);
        } else {
            SafeContent.set(this, root);
        }
        splitSwitch.requestFocus();
        loadApps();
    }

    @Override protected void onDestroy() {
        appLoader.shutdownNow();
        super.onDestroy();
    }

    private void buildSettingsSections() {
        appList.addView(sectionHeader("Kill Switch"));
        TextView killSwitchNote = text("In Android VPN settings, open Foxhole and enable Always-on VPN and Block connections without VPN. This also blocks apps excluded by split tunneling.", 12);
        killSwitchNote.setTextColor(0xff929b94);
        appList.addView(killSwitchNote, size(-1, -2));
        Button vpnSettings = actionButton("Android VPN settings", false);
        vpnSettings.setOnClickListener(v -> {
            try {
                startActivity(new android.content.Intent(android.provider.Settings.ACTION_VPN_SETTINGS));
            } catch (android.content.ActivityNotFoundException ignored) {
                android.widget.Toast.makeText(this, "VPN settings are not available on this device.", android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams vpnSettingsParams = size(-1, 40);
        vpnSettingsParams.topMargin = dp(8);
        vpnSettingsParams.bottomMargin = dp(12);
        appList.addView(vpnSettings, vpnSettingsParams);

        appList.addView(sectionHeader("Shield"));
        addShieldToggle("Block ads and trackers", "shield list ads");
        addShieldToggle("Block malicious domains", "shield list malware");
        TextView shieldNote = text("Lists download securely when you connect.", 11);
        shieldNote.setTextColor(0xff929b94);
        LinearLayout.LayoutParams shieldNoteParams = size(-1, -2);
        shieldNoteParams.bottomMargin = dp(10);
        appList.addView(shieldNote, shieldNoteParams);

        appList.addView(sectionHeader("Routing rules"));
        LinearLayout rulesHeading = new LinearLayout(this);
        rulesHeading.setGravity(Gravity.CENTER_VERTICAL);
        TextView rulesHint = text("Domains and IP networks", 12);
        rulesHint.setTextColor(0xff929b94);
        rulesHeading.addView(rulesHint, new LinearLayout.LayoutParams(0, dp(42), 1));
        Button addRule = actionButton("Add rule", false);
        rulesHeading.addView(addRule, size(100, 38));
        addRule.setOnClickListener(v -> showRuleDialog(-1));
        appList.addView(rulesHeading, size(-1, 44));
        ruleList = new LinearLayout(this);
        ruleList.setOrientation(LinearLayout.VERTICAL);
        appList.addView(ruleList);
        renderRules();
        appList.addView(sectionHeader("Apps"));

    }

    private void loadApps() {
        TextView status = text("Loading installed apps…", 14);
        status.setTextColor(0xff929b94);
        status.setPadding(dp(16), dp(18), dp(16), dp(18));
        appList.addView(status, size(-1, -2));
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
                if (apps.isEmpty()) status.setText("No launchable apps were found.");
                else {
                    appList.removeView(status);
                    appendAppRows(apps, 0);
                }
            });
        });
    }

    private void appendAppRows(List<AppInfo> apps, int offset) {
        if (isFinishing() || isDestroyed()) return;
        int end = Math.min(offset + 8, apps.size());
        for (int i = offset; i < end; i++) addAppRow(apps.get(i));
        if (end < apps.size()) appList.postOnAnimation(() -> appendAppRows(apps, end));
    }

    private void addShieldToggle(String label, String directive) {
        Switch toggle = new Switch(this);
        toggle.setText(label);
        toggle.setTextSize(14);
        toggle.setChecked(domainRules.contains(directive));
        styleSwitch(toggle, toggle.isChecked());
        toggle.setOnCheckedChangeListener((button, checked) -> {
            styleSwitch((Switch) button, checked);
            if (checked) {
                if (!domainRules.contains(directive)) domainRules.add(directive);
            } else {
                domainRules.remove(directive);
            }
        });
        appList.addView(toggle, size(-1, 48));
    }

    private void styleSwitch(Switch toggle, boolean enabled) {
        int[][] states = { new int[] { android.R.attr.state_checked }, new int[] {} };
        toggle.setThumbTintList(new ColorStateList(states, new int[] { 0xffa8ed68, 0xff929b94 }));
        toggle.setTrackTintList(new ColorStateList(states, new int[] { 0xff54743b, 0xff3a403b }));
        toggle.setTextColor(enabled ? 0xffa8ed68 : 0xff929b94);
    }

    private TextView sectionHeader(String label) {
        TextView header = text(label, 17);
        header.setTypeface(null, Typeface.BOLD);
        header.setGravity(Gravity.CENTER_VERTICAL);
        return header;
    }

    private void showRuleDialog(int index) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), dp(8), dp(20), 0);
        EditText domain = new EditText(this);
        domain.setSingleLine(true);
        domain.setHint("example.org or 192.0.2.0/24");
        domain.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        fields.addView(domain, size(-1, 50));

        Spinner path = new Spinner(this);
        String[] labels = {"Use VPN", "Connect directly", "Block domain", "Bypass IP network", "Shield allow", "Shield block"};
        String[] rules = {"proxy vpn", "proxy direct", "proxy block", "tun direct", "shield allow", "shield block"};
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
            this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        path.setAdapter(adapter);
        fields.addView(path, size(-1, 48));

        if (index >= 0) {
            String[] existing = domainRules.get(index).split("\\s+", 3);
            if (existing.length == 3) {
                domain.setText(existing[2]);
                for (int i = 0; i < rules.length; i++) {
                    if (rules[i].equals(existing[0] + " " + existing[1])) path.setSelection(i);
                }
            }
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(index < 0 ? "Add routing rule" : "Edit routing rule")
            .setView(fields)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = domain.getText().toString().trim();
            int selected = path.getSelectedItemPosition();
            if (value.isEmpty() || value.matches(".*[\\s#].*")) {
                domain.setError("Enter a domain or an IP network.");
                return;
            }
            if (selected == 3 && android.os.Build.VERSION.SDK_INT < 33) {
                domain.setError("IP bypass requires Android 13 or later.");
                return;
            }
            String rule = rules[selected] + " " + value;
            List<String> candidate = new ArrayList<>(domainRules);
            if (index < 0) candidate.add(rule);
            else candidate.set(index, rule);
            String validation = NativeCore.validateRoutingRules(rulesText(candidate));
            if (!"OK".equals(validation)) {
                domain.setError(validation != null && validation.startsWith("ERR:")
                    ? validation.substring(4) : "Could not validate the routing rule.");
                return;
            }
            domainRules.clear();
            domainRules.addAll(candidate);
            renderRules();
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void renderRules() {
        if (ruleList == null) return;
        ruleList.removeAllViews();
        for (int i = 0; i < domainRules.size(); i++) {
            int index = i;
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
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), 0, dp(8), 0);
            row.setBackground(shape(0xff202722, 0xff2a332d, 9));
            TextView domain = text(fields[2], 14);
            domain.setSingleLine(true);
            domain.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams domainParams = new LinearLayout.LayoutParams(0, dp(40), 1);
            row.addView(domain, domainParams);
            TextView kind = text(label, 10);
            kind.setTextColor(("BLOCK".equals(label) || "SHIELD".equals(label)) ? 0xffff927e : 0xffa8ed68);
            row.addView(kind, size(-2, 36));
            row.setFocusable(true);
            row.setContentDescription("Edit " + fields[2] + " routing rule");
            row.setOnClickListener(v -> showRuleDialog(index));
            TextView remove = text("×", 22);
            remove.setTextColor(0xff929b94);
            remove.setGravity(Gravity.CENTER);
            remove.setContentDescription("Remove " + fields[2] + " routing rule");
            remove.setFocusable(true);
            remove.setBackground(focusBackground(0xff202722, 0xff2a332d, 0xff29352d, 0xffa8ed68));
            remove.setOnClickListener(v -> {
                if (index >= 0 && index < domainRules.size()) domainRules.remove(index);
                renderRules();
            });
            LinearLayout.LayoutParams removeParams = size(36, 36);
            removeParams.leftMargin = dp(8);
            row.addView(remove, removeParams);
            LinearLayout.LayoutParams rowParams = size(-1, 44);
            rowParams.topMargin = dp(4);
            ruleList.addView(row, rowParams);
        }
    }

    private static String rulesText(List<String> rules) {
        StringBuilder text = new StringBuilder();
        for (String rule : rules) {
            if (text.length() > 0) text.append('\n');
            text.append(rule);
        }
        return text.toString();
    }

    private void addAppRow(AppInfo app) {
        String packageName = app.packageName;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(6), dp(12), dp(6));
        row.setFocusable(true);
        row.setBackground(focusBackground(0xff191d1a, 0xff191d1a, 0xff29352d, 0xffa8ed68));

        ImageView icon = new ImageView(this);
        if (app.icon != null) icon.setImageDrawable(app.icon);
        else icon.setImageResource(android.R.drawable.sym_def_app_icon);
        row.addView(icon, size(36, 36));

        TextView label = text(app.label, 14);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, dp(46), 1);
        labelParams.leftMargin = dp(12);
        row.addView(label, labelParams);

        CheckBox check = new CheckBox(this);
        check.setButtonTintList(new ColorStateList(
            new int[][] { new int[] { android.R.attr.state_checked }, new int[] {} },
            new int[] { 0xffa8ed68, 0xff929b94 }
        ));
        check.setChecked(selectedPackages.contains(packageName));
        check.setContentDescription("Use " + app.label + " with Foxhole VPN");
        check.setOnCheckedChangeListener((button, checked) -> {
            if (checked) selectedPackages.add(packageName);
            else selectedPackages.remove(packageName);
        });
        row.addView(check, size(48, 46));
        row.setContentDescription(app.label);
        row.setOnClickListener(v -> check.setChecked(!check.isChecked()));
        appList.addView(row, size(-1, 58));
        View divider = new View(this);
        divider.setBackgroundColor(0xff2a332d);
        appList.addView(divider, size(-1, 1));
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

    private void updateModeNote() {
        if (modeNote == null || splitSwitch == null) return;
        modeNote.setText(splitSwitch.isChecked()
            ? "On: checked apps use VPN; others bypass it."
            : "Off: all apps use VPN. Foxhole stays outside.");
    }

    private Button actionButton(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(primary ? 0xff101311 : Color.WHITE);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setBackground(shape(primary ? 0xffa8ed68 : 0xff202722, primary ? 0xffa8ed68 : 0xff2a332d, 10));
        button.setFocusable(true);
        return button;
    }

    private LinearLayout card() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(14), dp(12), dp(14), dp(12));
        view.setBackground(shape(0xff191d1a, 0xff2a332d, 14));
        return view;
    }

    private StateListDrawable focusBackground(int normal, int normalBorder, int focused, int focusedBorder) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_pressed }, shape(focused, focusedBorder, 8));
        states.addState(new int[] { android.R.attr.state_focused }, shape(focused, focusedBorder, 8));
        states.addState(new int[] {}, shape(normal, normalBorder, 8));
        return states;
    }

    private GradientDrawable shape(int color, int border, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        drawable.setStroke(dp(1), border);
        return drawable;
    }

    private TextView text(String value, int sp) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.WHITE);
        view.setTextSize(sp);
        return view;
    }

    private LinearLayout.LayoutParams size(int width, int height) {
        return new LinearLayout.LayoutParams(width < 0 ? width : dp(width), height < 0 ? height : dp(height));
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
