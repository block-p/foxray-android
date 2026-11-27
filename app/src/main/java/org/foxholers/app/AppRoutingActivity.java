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
        loadApps();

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
            setContentView(host);
        } else {
            setContentView(root);
        }
        splitSwitch.requestFocus();
    }

    private void loadApps() {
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
        addRule.setOnClickListener(v -> showRuleDialog());
        appList.addView(rulesHeading, size(-1, 44));
        ruleList = new LinearLayout(this);
        ruleList.setOrientation(LinearLayout.VERTICAL);
        appList.addView(ruleList);
        renderRules();
        appList.addView(sectionHeader("Apps"));

        LinkedHashMap<String, LauncherActivityInfo> unique = new LinkedHashMap<>();
        try {
            LauncherApps launcher = (LauncherApps) getSystemService(Context.LAUNCHER_APPS_SERVICE);
            UserHandle user = Process.myUserHandle();
            for (LauncherActivityInfo activity : launcher.getActivityList(null, user)) {
                String packageName = activity.getApplicationInfo().packageName;
                if (!packageName.equals(getPackageName())) unique.putIfAbsent(packageName, activity);
            }
        } catch (RuntimeException ignored) {}

        List<LauncherActivityInfo> apps = new ArrayList<>(unique.values());
        Collections.sort(apps, (a, b) -> a.getLabel().toString().compareToIgnoreCase(b.getLabel().toString()));
        if (apps.isEmpty()) {
            TextView empty = text("No launchable apps were found.", 14);
            empty.setTextColor(0xff929b94);
            empty.setPadding(dp(16), dp(18), dp(16), dp(18));
            appList.addView(empty);
            return;
        }
        for (LauncherActivityInfo app : apps) addAppRow(app);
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

    private void showRuleDialog() {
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

        new AlertDialog.Builder(this)
            .setTitle("Routing rule")
            .setView(fields)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add", (dialog, which) -> {
                String value = domain.getText().toString().trim();
                List<String> candidate = new ArrayList<>(domainRules);
                candidate.add(rules[path.getSelectedItemPosition()] + " " + value);
                String validation;
                try { validation = NativeCore.validateRoutingRules(rulesText(candidate)); }
                catch (Throwable error) { validation = "ERR:Routing rules are unavailable."; }
                if (!"OK".equals(validation)) {
                    String message = validation != null && validation.startsWith("ERR:")
                        ? validation.substring(4) : "Could not validate the routing rule.";
                    android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                domainRules.add(candidate.get(candidate.size() - 1));
                renderRules();
            })
            .show();
    }

    private void renderRules() {
        if (ruleList == null) return;
        ruleList.removeAllViews();
        for (String rule : domainRules) {
            String[] fields = rule.split("\\s+");
            if (fields.length != 3 || ("shield".equals(fields[0]) && "list".equals(fields[1]))) continue;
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
            int index = domainRules.indexOf(rule);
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

    private void addAppRow(LauncherActivityInfo app) {
        String packageName = app.getApplicationInfo().packageName;
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(6), dp(12), dp(6));
        row.setFocusable(true);
        row.setBackground(focusBackground(0xff191d1a, 0xff191d1a, 0xff29352d, 0xffa8ed68));

        ImageView icon = new ImageView(this);
        try { icon.setImageDrawable(app.getIcon(0)); }
        catch (RuntimeException ignored) { icon.setImageResource(android.R.drawable.sym_def_app_icon); }
        row.addView(icon, size(36, 36));

        TextView label = text(app.getLabel().toString(), 14);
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
        check.setContentDescription("Use " + app.getLabel() + " with Foxhole VPN");
        check.setOnCheckedChangeListener((button, checked) -> {
            if (checked) selectedPackages.add(packageName);
            else selectedPackages.remove(packageName);
        });
        row.addView(check, size(48, 46));
        row.setContentDescription(app.getLabel().toString());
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
