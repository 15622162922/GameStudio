package studio.handheld.sidebar;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

public class SidebarView extends FrameLayout {
    final int mint = 0xff80dcf9, white = 0xffeff5fa, muted = 0xffb4c7d4;
    Context c;
    DeviceAdapter adapter;
    String pkg;
    boolean overlay, collapsed = false;
    int tab = 1;
    Runnable close;
    LinearLayout shell, rail, body, headingRow;
    android.content.SharedPreferences prefs;
    Typeface icons;
    boolean fan = false;
    String[] titles = {"控制", "性能", "实验功能"};

    public SidebarView(Context c, String pkg, boolean overlay, Runnable close) {
        super(c);
        this.c = c;
        adapter = DeviceAdapter.create(c);
        this.pkg = pkg;
        this.overlay = overlay;
        this.close = close;
        prefs = c.getSharedPreferences("profiles", 0);
        icons = Typeface.createFromAsset(c.getAssets(), "material-icons.ttf");
        setBackgroundColor(overlay ? 0x00000000 : 0xff101d28);
        setFocusableInTouchMode(true);
        render();
        requestFocus();
    }

    int dp(float n) {
        return (int) (n * getResources().getDisplayMetrics().density + .5f);
    }

    String scope() {
        return prefs.getBoolean(pkg + ".independent", false) ? pkg : "global";
    }

    String key(String k) {
        return scope() + "." + k;
    }

    void save(String k, String v) {
        prefs.edit().putString(key(k), v).apply();
    }

    String value(String k, String v) {
        return prefs.getString(key(k), v);
    }

    GradientDrawable bg(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(5));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    TextView text(String s, int size, int color) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    void focus(View v) {
        v.setFocusable(true);
        v.setFocusableInTouchMode(false);
        v.setOnFocusChangeListener(
                (w, f) -> {
                    View surface = w;
                    if (w.getParent() instanceof View
                            && "item".equals(((View) w.getParent()).getTag()))
                        surface = (View) w.getParent();
                    surface.setBackground(bg(f ? 0xff355064 : 0xff20384a, 0));
                });
    }

    TextView button(String s, Runnable action) {
        TextView v = text(s, 12, white);
        v.setTag(s);
        v.setPadding(dp(12), dp(8), dp(12), dp(8));
        focus(v);
        v.setOnClickListener(w -> action.run());
        return v;
    }

    boolean rendering = false;
    boolean entering = false;

    void enter(int index) {
        tab = index;
        if (entering) return;
        if (collapsed) {
            render();
            return;
        }
        entering = true;
        final int[] xs = new int[3], ys = new int[3];
        int[] root = new int[2];
        getLocationOnScreen(root);
        final java.util.ArrayList<View> labels = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) {
            View row = rail.findViewWithTag("tab" + i);
            int[] pos = new int[2];
            row.getLocationOnScreen(pos);
            xs[i] = pos[0] - root[0];
            ys[i] = pos[1] - root[1];
        }
        for (int i = 0; i < rail.getChildCount(); i++) {
            View v = rail.getChildAt(i);
            TextView source =
                    v instanceof TextView
                            ? (TextView) v
                            : v instanceof LinearLayout && ((LinearLayout) v).getChildCount() > 1
                                    ? (TextView) ((LinearLayout) v).getChildAt(1)
                                    : null;
            if (source == null) continue;
            int[] pos = new int[2];
            source.getLocationOnScreen(pos);
            TextView copy = text(source.getText().toString(), 18, white);
            copy.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, source.getTextSize());
            copy.setPadding(
                    source.getPaddingLeft(),
                    source.getPaddingTop(),
                    source.getPaddingRight(),
                    source.getPaddingBottom());
            FrameLayout.LayoutParams lp =
                    new FrameLayout.LayoutParams(source.getWidth(), source.getHeight());
            lp.leftMargin = pos[0] - root[0];
            lp.topMargin = pos[1] - root[1];
            copy.setLayoutParams(lp);
            labels.add(copy);
        }
        collapsed = true;
        render();
        for (View label : labels) addView(label);
        getViewTreeObserver()
                .addOnPreDrawListener(
                        new android.view.ViewTreeObserver.OnPreDrawListener() {
                            public boolean onPreDraw() {
                                getViewTreeObserver().removeOnPreDrawListener(this);
                                int[] origin = new int[2];
                                getLocationOnScreen(origin);
                                for (int i = 0; i < 3; i++) {
                                    View row = rail.findViewWithTag("tab" + i);
                                    int[] pos = new int[2];
                                    row.getLocationOnScreen(pos);
                                    row.setTranslationX(xs[i] - (pos[0] - origin[0]));
                                    row.setTranslationY(ys[i] - (pos[1] - origin[1]));
                                    row.animate()
                                            .translationX(0)
                                            .translationY(0)
                                            .setDuration(260)
                                            .setInterpolator(
                                                    new android.view.animation
                                                            .DecelerateInterpolator())
                                            .start();
                                }
                                View content = shell.getChildAt(1);
                                content.setAlpha(0);
                                content.setTranslationX(dp(12));
                                content.animate()
                                        .alpha(1)
                                        .translationX(0)
                                        .setStartDelay(60)
                                        .setDuration(200)
                                        .start();
                                for (View label : labels)
                                    label.animate()
                                            .alpha(0)
                                            .translationX(-dp(18))
                                            .setDuration(150)
                                            .withEndAction(() -> removeView(label))
                                            .start();
                                postDelayed(
                                        () -> {
                                            entering = false;
                                            if (headingRow != null
                                                    && !((TextView) headingRow.getChildAt(0))
                                                            .getText()
                                                            .toString()
                                                            .equals(titles[tab])) render();
                                        },
                                        270);
                                return true;
                            }
                        });
    }

    void render() {
        rendering = true;
        View old = findFocus();
        Object tag = old == null ? null : old.getTag();
        dismissChoices();
        if (shell == null) {
            shell = new LinearLayout(c);
            shell.setOrientation(LinearLayout.HORIZONTAL);
            shell.setBackgroundColor(0xf0142a3c);
            addView(
                    shell,
                    new FrameLayout.LayoutParams(
                            getResources().getDisplayMetrics().widthPixels / 3, -1, Gravity.RIGHT));
        } else shell.removeAllViews();
        rail = column();
        rail.setPadding(dp(8), dp(collapsed ? 82 : 24), dp(4), dp(12));
        shell.addView(rail, new LinearLayout.LayoutParams(collapsed ? dp(44) : -1, -1));
        String[] glyph = {"\uea28", "\ue9e4", "\uea4b"};
        if (!collapsed) {
            String name = pkg;
            try {
                name =
                        c.getPackageManager()
                                .getApplicationLabel(
                                        c.getPackageManager().getApplicationInfo(pkg, 0))
                                .toString();
            } catch (Exception ignored) {
            }
            TextView app = text(name, 24, white);
            app.setPadding(dp(12), 0, dp(12), dp(24));
            rail.addView(app);
        }
        for (int i = 0; i < 3; i++) {
            final int n = i;
            LinearLayout r = new LinearLayout(c);
            r.setGravity(collapsed ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
            r.setPadding(dp(collapsed ? 0 : 12), 0, dp(collapsed ? 0 : 12), 0);
            r.setTag("tab" + i);
            TextView icon = text(glyph[i], 19, i == tab ? mint : muted);
            icon.setTypeface(icons);
            icon.setGravity(Gravity.CENTER);
            r.addView(icon, new LinearLayout.LayoutParams(dp(28), dp(32)));
            if (!collapsed) {
                TextView label = text(titles[i], 18, white);
                label.setPadding(dp(16), 0, 0, 0);
                r.addView(label);
            }
            focus(r);
            r.setContentDescription(titles[i]);
            r.setOnFocusChangeListener(
                    (v, f) -> {
                        v.setBackground(bg(f ? 0xff355064 : 0xff20384a, 0));
                        if (f && collapsed && !rendering && !entering && tab != n) {
                            tab = n;
                            post(() -> render());
                        }
                    });
            r.setOnClickListener(v -> enter(n));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(36));
            rp.bottomMargin = dp(6);
            rail.addView(r, rp);
            r.setBackground(bg(i == tab ? 0xff355b70 : 0xff20384a, 0));
        }
        if (!collapsed) {
            if (!overlay) {
                rail.addView(
                        button("启用侧栏", () -> settings(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
                rail.addView(
                        button(
                                "预览覆盖层",
                                () -> {
                                    if (SidebarService.instance != null) {
                                        close.run();
                                        new Handler()
                                                .postDelayed(
                                                        () -> SidebarService.instance.toggle(),
                                                        400);
                                    } else Toast.makeText(c, "请先启用侧栏服务", Toast.LENGTH_SHORT).show();
                                }));
            }
            rendering = false;
            post(() -> navFocus(rail.findViewWithTag("tab" + tab)));
            return;
        }
        LinearLayout right = column();
        right.setPadding(dp(8), dp(20), dp(12), dp(16));
        shell.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
        headingRow = new LinearLayout(c);
        headingRow.addView(text(titles[tab], 22, white), new LinearLayout.LayoutParams(-1, dp(32)));
        right.addView(headingRow);
        TextView appName = text(appName(), 12, muted);
        right.addView(appName, new LinearLayout.LayoutParams(-1, dp(30)));
        ScrollView scroll = new ScrollView(c);
        body = column();
        scroll.addView(body);
        right.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (tab == 0) controls();
        else if (tab == 1) performance();
        else experimental();
        for (int i = 0; i < body.getChildCount(); i++) {
            View item = body.getChildAt(i);
            item.setBackground(bg(0xff20384a, 0));
            item.setPadding(dp(8), 0, dp(8), 0);
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(-1, item instanceof Curve ? dp(145) : dp(36));
            lp.bottomMargin = dp(6);
            item.setLayoutParams(lp);
        }
        rendering = false;
        post(
                () -> {
                    View target =
                            tag == null
                                    ? null
                                    : findViewWithTag(
                                            tag.toString().startsWith("tab") ? "tab" + tab : tag);
                    if (target != null) navFocus(target);
                    else navFocus(rail.findViewWithTag("tab" + tab));
                });
    }

    void note(String s) {}

    void line() {}

    LinearLayout choices;
    String choiceKey;
    String[] choiceOptions;
    int choiceIndex;
    View choiceAnchor;
    boolean editingCurve;

    void focusChoice() {
        View v = choices.getChildAt(choiceIndex);
        if (v.isFocusable()) navFocus(v);
        else if (v instanceof android.view.ViewGroup)
            navFocus(((android.view.ViewGroup) v).getChildAt(0));
    }

    void dismissChoices() {
        if (choices != null) {
            removeView(choices);
            choices = null;
            if (choiceAnchor != null) choiceAnchor.requestFocus();
        }
    }

    void showChoices(View anchor, String label, String k, String[] options, String selected) {
        dismissChoices();
        choiceKey = k;
        choiceOptions = options;
        choiceAnchor = anchor;
        choiceIndex = Math.max(0, java.util.Arrays.asList(options).indexOf(selected));
        choices = column();
        choices.setPadding(dp(4), dp(4), dp(4), dp(4));
        choices.setElevation(dp(12));
        choices.setBackground(bg(0xff24343a, 0xff415159));
        for (int n = 0; n < options.length; n++) {
            final int index = n;
            TextView item = button(options[n], () -> selectChoice(index));
            item.setTextSize(12);
            item.setSingleLine(true);
            item.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.setPadding(dp(8), 0, dp(8), 0);
            if (k.equals("network-wifi") && n < wifiRows.length()) {
                LinearLayout line = new LinearLayout(c);
                line.setGravity(Gravity.CENTER_VERTICAL);
                line.addView(item, new LinearLayout.LayoutParams(0, dp(36), 1));
                TextView signal = text("\ue63e", 18, white);
                signal.setTypeface(icons);
                signal.setGravity(Gravity.CENTER);
                int rssi = wifiRows.optJSONObject(n).optInt("rssi", -127);
                signal.setAlpha(rssi > -65 ? 1f : rssi > -80 ? .65f : .3f);
                signal.setContentDescription("Wi-Fi信号 " + rssi + " dBm");
                line.addView(signal, new LinearLayout.LayoutParams(dp(28), dp(36)));
                choices.addView(line, new LinearLayout.LayoutParams(-1, dp(36)));
            } else choices.addView(item, new LinearLayout.LayoutParams(-1, dp(36)));
        }
        choices.setAlpha(0);
        choices.animate().alpha(1).setDuration(140).start();
        int[] loc = new int[2], origin = new int[2];
        anchor.getLocationOnScreen(loc);
        getLocationOnScreen(origin);
        int w =
                Math.min(
                        shell.getWidth() - dp(16),
                        Math.max(anchor.getWidth(), dp(k.startsWith("network-") ? 200 : 170)));
        int h = dp(8 + options.length * 36);
        int below = loc[1] - origin[1] + anchor.getHeight() + dp(3);
        int top =
                below + h <= getHeight() - dp(10)
                        ? below
                        : Math.max(dp(8), loc[1] - origin[1] - h - dp(3));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.leftMargin =
                Math.max(
                        getWidth() - shell.getWidth() + dp(8),
                        Math.min(
                                getWidth() - w - dp(8),
                                loc[0] - origin[0] + anchor.getWidth() - w));
        lp.topMargin = top;
        addView(choices, lp);
        focusChoice();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN && event.getX() < shell.getLeft()) {
            dismissChoices();
            close.run();
            return true;
        }
        if (choices != null && event.getAction() == MotionEvent.ACTION_DOWN) {
            android.graphics.Rect r = new android.graphics.Rect();
            choices.getHitRect(r);
            if (!r.contains((int) event.getX(), (int) event.getY())) {
                dismissChoices();
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    void selectChoice(int n) {
        String k = choiceKey;
        String v = choiceOptions[n];
        dismissChoices();
        if (k.startsWith("network-")) {
            boolean wifi = k.equals("network-wifi");
            org.json.JSONArray rows = wifi ? wifiRows : btRows;
            if (n >= rows.length()) {
                settings(wifi ? Settings.ACTION_WIFI_SETTINGS : Settings.ACTION_BLUETOOTH_SETTINGS);
                return;
            }
            try {
                org.json.JSONObject request =
                        DeviceTasks.command(wifi ? "wifi-connect" : "bt-connect")
                                .put("id", rows.getJSONObject(n).get("id"));
                adapter.execute(
                        request,
                        result -> {
                            if (!result.optBoolean("ok")) DeviceTasks.error(c, result);
                            else Toast.makeText(c, "已请求连接", Toast.LENGTH_SHORT).show();
                        });
            } catch (Exception e) {
                Toast.makeText(c, "无法读取设备", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (k.equals("fps")) {
            try {
                org.json.JSONObject request =
                        DeviceTasks.command("fps")
                                .put("package", pkg)
                                .put("value", v.equals("不限制") ? 0 : Integer.parseInt(v));
                adapter.execute(
                        request,
                        result -> {
                            if (result.optBoolean("ok")) {
                                save(k, v);
                                render();
                                Toast.makeText(c, "限帧配置已下发", Toast.LENGTH_SHORT).show();
                            } else DeviceTasks.error(c, result);
                        });
            } catch (Exception e) {
                Toast.makeText(c, "限帧请求失败", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        save(k, v);
        if (k.equals("fan") && SidebarService.instance != null) SidebarService.instance.applyFan();
        if (k.equals("algorithm") || k.equals("factor")) {
            configureGeneration(k, v);
            return;
        }
        if (k.equals("hud") && SidebarService.instance != null)
            SidebarService.instance.refreshHud();
        render();
    }

    void dropdown(String label, String k, String[] options, String def, boolean rebuild) {
        LinearLayout row = new LinearLayout(c);
        row.setTag("item");
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(text(label, 12, white), new LinearLayout.LayoutParams(0, dp(40), 1));
        String selected =
                k.equals("algorithm") && FrameGeneration.instance == null ? "不启用" : value(k, def);
        if (k.equals("hud")) selected = selected.split(" · ")[0];
        if (!java.util.Arrays.asList(options).contains(selected)) selected = def;
        final String chosen = selected;
        TextView b = button(selected + "  ▾", () -> {});
        b.setTag("choice-" + k);
        b.setOnClickListener(v -> showChoices(v, label, k, options, chosen));
        b.setBackground(bg(0xff20384a, 0));
        b.setMinWidth(dp(62));
        b.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, dp(34));
        bp.setMargins(dp(12), dp(3), 0, dp(3));
        row.addView(b, bp);
        body.addView(row);
    }

    void slider(
            String label,
            String k,
            int min,
            int max,
            int def,
            String unit,
            java.util.function.IntConsumer changed) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setTag("item");
        boolean live = k.equals("volume") || k.equals("brightness");
        int initial = live ? def : Integer.parseInt(value(k, "" + def));
        TextView title = text(label, 12, white);
        row.addView(title, new LinearLayout.LayoutParams(dp(35), -1));
        TextView number = text(initial + unit, 13, muted);
        number.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        SeekBar seek = new SeekBar(c);
        seek.setTag("slider-" + k);
        seek.setMax(max - min);
        seek.setProgress(Math.max(0, initial - min));
        seek.setKeyProgressIncrement(1);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(mint));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(white));
        focus(seek);
        seek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    public void onStartTrackingTouch(SeekBar v) {}

                    public void onStopTrackingTouch(SeekBar v) {}

                    public void onProgressChanged(SeekBar v, int p, boolean from) {
                        if (from) {
                            int n = p + min;
                            number.setText(n + unit);
                            if (changed != null) changed.accept(n);
                            else save(k, "" + n);
                        }
                    }
                });
        row.addView(seek, new LinearLayout.LayoutParams(0, -1, 1));
        row.addView(number, new LinearLayout.LayoutParams(dp(36), -1));
        body.addView(row);
    }

    String appName() {
        try {
            return c.getPackageManager()
                    .getApplicationLabel(c.getPackageManager().getApplicationInfo(pkg, 0))
                    .toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    void performance() {
        Switch profile = new Switch(c);
        profile.setTag("profile");
        focus(profile);
        profile.setText("应用独立配置");
        profile.setTextColor(white);
        profile.setTextSize(12);
        profile.setChecked(prefs.getBoolean(pkg + ".independent", false));
        profile.setThumbTintList(android.content.res.ColorStateList.valueOf(mint));
        profile.setOnCheckedChangeListener(
                (v, on) -> {
                    android.content.SharedPreferences.Editor ed = prefs.edit();
                    if (on && !prefs.getBoolean(pkg + ".created", false)) {
                        for (java.util.Map.Entry<String, ?> e : prefs.getAll().entrySet())
                            if (e.getKey().startsWith("global.") && e.getValue() instanceof String)
                                ed.putString(pkg + e.getKey().substring(6), (String) e.getValue());
                        ed.putBoolean(pkg + ".created", true);
                    }
                    ed.putBoolean(pkg + ".independent", on).apply();
                    if (SidebarService.instance != null) SidebarService.instance.applyProfile(pkg);
                    render();
                });
        body.addView(profile);
        dropdown("帧率上限", "fps", adapter.fpsOptions(), "不限制", false);
        dropdown("风扇", "fan", new String[] {"原厂自动", "自定义曲线"}, "原厂自动", true);
        if (value("fan", "原厂自动").equals("自定义曲线")) body.addView(new Curve(c));
        dropdown("性能监控", "hud", new String[] {"关闭", "极简", "标准", "详细"}, "关闭", false);
    }

    void controls() {
        slider(
                "亮度",
                "brightness",
                2,
                100,
                Math.max(2, Math.round(adapter.brightness() * 100f / 255)),
                "%",
                n ->
                        applyDevice(
                                DeviceAdapter.Feature.BRIGHTNESS,
                                Math.max(5, Math.round(n * 2.55f))));
        slider(
                "音量",
                "volume",
                0,
                100,
                Math.round(adapter.volume() * 100f / Math.max(1, adapter.maxVolume())),
                "%",
                n ->
                        applyDevice(
                                DeviceAdapter.Feature.VOLUME,
                                Math.round(n * adapter.maxVolume() / 100f)));
        slider(
                "震动",
                "vibration_percent",
                0,
                100,
                50,
                "%",
                n -> {
                    save("vibration_percent", "" + n);
                    applyDevice(DeviceAdapter.Feature.VIBRATION, Math.round(n * 2.55f));
                });
        networkRow(true);
        networkRow(false);
    }

    org.json.JSONArray wifiRows = new org.json.JSONArray(), btRows = new org.json.JSONArray();

    void networkRow(boolean wifi) {
        LinearLayout row = new LinearLayout(c);
        row.setTag("item");
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(
                text(wifi ? "Wi-Fi" : "蓝牙", 14, white), new LinearLayout.LayoutParams(dp(38), -1));
        TextView current = text("", 10, 0x85eff5fa);
        current.setSingleLine(true);
        current.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(current, new LinearLayout.LayoutParams(0, -1, 1));
        TextView list = button("▾", () -> {});
        Switch toggle = new Switch(c);
        toggle.setThumbTintList(
                new android.content.res.ColorStateList(
                        new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
                        new int[] {mint, 0xff89989e}));
        toggle.setTrackTintList(android.content.res.ColorStateList.valueOf(0xff4b7067));
        focus(toggle);
        toggle.setEnabled(false);
        list.setEnabled(false);
        row.addView(list, new LinearLayout.LayoutParams(dp(28), -1));
        row.addView(toggle, new LinearLayout.LayoutParams(dp(42), -1));
        body.addView(row);
        adapter.execute(
                DeviceTasks.command(wifi ? "networks" : "bluetooth"),
                result -> {
                    if (!row.isAttachedToWindow()) return;
                    if (!result.optBoolean("ok")) {
                        list.setEnabled(true);
                        list.setOnClickListener(v -> DeviceTasks.error(c, result));
                        return;
                    }
                    boolean enabled = result.optBoolean("enabled");
                    if (wifi) wifiRows = result.optJSONArray("rows");
                    else btRows = result.optJSONArray("rows");
                    org.json.JSONArray entries = wifi ? wifiRows : btRows;
                    if (entries != null)
                        for (int i = 0; i < entries.length(); i++) {
                            org.json.JSONObject entry = entries.optJSONObject(i);
                            if (entry.optBoolean("connected"))
                                current.setText(entry.optString("name"));
                        }
                    toggle.setChecked(enabled);
                    toggle.setEnabled(true);
                    list.setEnabled(enabled);
                    toggle.setOnCheckedChangeListener(
                            (v, on) -> {
                                toggle.setEnabled(false);
                                try {
                                    adapter.execute(
                                            DeviceTasks.command(wifi ? "wifi-toggle" : "bt-toggle")
                                                    .put("enabled", on),
                                            reply -> {
                                                if (!reply.optBoolean("ok"))
                                                    DeviceTasks.error(c, reply);
                                                postDelayed(
                                                        () -> {
                                                            if (isAttachedToWindow()) render();
                                                        },
                                                        1200);
                                            });
                                } catch (Exception ignored) {
                                }
                            });
                    list.setOnClickListener(
                            v -> {
                                org.json.JSONArray data = wifi ? wifiRows : btRows;
                                String[] labels = new String[data.length() + 1];
                                for (int i = 0; i < data.length(); i++) {
                                    org.json.JSONObject item = data.optJSONObject(i);
                                    String status;
                                    if (wifi) {
                                        int rssi = item.optInt("rssi", -127);
                                        status =
                                                rssi <= -127
                                                        ? "不在范围"
                                                        : android.net.wifi.WifiManager
                                                                        .calculateSignalLevel(
                                                                                rssi, 5)
                                                                + "/4 格";
                                        if (item.optBoolean("connected"))
                                            status = "已连接 · " + status;
                                    } else status = item.optBoolean("connected") ? "已连接" : "已配对";
                                    labels[i] =
                                            item.optString("name", "未命名")
                                                    + (item.optBoolean("connected") ? "  ✓" : "");
                                }
                                labels[data.length()] = "前往系统设置";
                                showChoices(
                                        v,
                                        wifi ? "Wi-Fi" : "蓝牙",
                                        wifi ? "network-wifi" : "network-bt",
                                        labels,
                                        labels[0]);
                            });
                });
    }

    void experimental() {
        dropdown("补帧", "algorithm", new String[] {"不启用", "WFG", "LSFG"}, "不启用", true);
        dropdown("倍数", "factor", new String[] {"X2", "X4"}, "X2", true);
    }

    void configureGeneration(String k, String v) {
        if (k.equals("factor") && FrameGeneration.instance == null) {
            render();
            return;
        }
        if (k.equals("algorithm") && v.equals("不启用")) {
            FrameGeneration.stop(c);
            render();
            return;
        }
        FrameGeneration.backend = value("algorithm", "不启用").equals("LSFG") ? 1 : 0;
        FrameGeneration.multiplier = value("factor", "X2").equals("X4") ? 4 : 2;
        FrameGeneration.invalidateRate();
        if (FrameGeneration.instance != null) FrameGeneration.instance.reset = true;
        if (!value("algorithm", "不启用").equals("不启用") && FrameGeneration.instance == null) {
            FrameGeneration.requestEpoch++;
            close.run();
            Intent intent =
                    new Intent(c, CaptureConsentActivity.class)
                            .putExtra("package", pkg)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            postDelayed(() -> c.startActivity(intent), 300);
        } else render();
    }

    void settings(String action) {
        close.run();
        c.startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    public void animateIn() {
        shell.setTranslationX(getResources().getDisplayMetrics().widthPixels / 3f);
        shell.animate()
                .translationX(0)
                .setDuration(320)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    public void animateOut(Runnable end) {
        shell.animate().translationX(shell.getWidth()).setDuration(260).withEndAction(end).start();
    }

    void applyDevice(DeviceAdapter.Feature feature, int value) {
        DeviceAdapter.Result result = adapter.apply(feature, value);
        if (!result.applied) Toast.makeText(c, result.message, Toast.LENGTH_SHORT).show();
    }

    void navFocus(View target) {
        if (target == null) return;
        if (isInTouchMode()) target.requestFocusFromTouch();
        else target.requestFocus();
    }

    void firstControl() {
        if (body == null) return;
        for (int i = 0; i < body.getChildCount(); i++) {
            java.util.ArrayList<View> fs = body.getChildAt(i).getFocusables(View.FOCUS_FORWARD);
            for (View v : fs)
                if (v.isEnabled()) {
                    navFocus(v);
                    return;
                }
        }
    }

    View itemOf(View focused) {
        if (body == null) return null;
        View v = focused;
        while (v != null && v.getParent() != body) {
            if (!(v.getParent() instanceof View)) return null;
            v = (View) v.getParent();
        }
        return v;
    }

    boolean moveItem(View focused, int direction) {
        View item = itemOf(focused);
        if (item == null) return false;
        int start = body.indexOfChild(item);
        for (int i = start + direction; i >= 0 && i < body.getChildCount(); i += direction) {
            for (View v : body.getChildAt(i).getFocusables(View.FOCUS_FORWARD))
                if (v.isEnabled()) {
                    navFocus(v);
                    return true;
                }
        }
        return true;
    }

    boolean control(int k) {
        if (entering) {
            if (k == 19 || k == 20) tab = Math.max(0, Math.min(2, tab + (k == 20 ? 1 : -1)));
            else if (k == 4 || k == 97) close.run();
            return true;
        }
        View f = findFocus();
        if (!collapsed && (k == 19 || k == 20 || k == 21 || k == 22)) {
            int next =
                    (k == 19 || k == 20) ? Math.max(0, Math.min(2, tab + (k == 20 ? 1 : -1))) : tab;
            enter(next);
            return true;
        }
        if (choices != null) {
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B) {
                dismissChoices();
                return true;
            }
            if (k == 19 || k == 20) {
                choiceIndex =
                        Math.max(
                                0,
                                Math.min(
                                        choiceOptions.length - 1,
                                        choiceIndex + (k == 20 ? 1 : -1)));
                focusChoice();
                return true;
            }
            if (k == 23 || k == 96 || k == 66) {
                selectChoice(choiceIndex);
                return true;
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_BUTTON_B || k == KeyEvent.KEYCODE_BACK) {
            if (editingCurve) {
                editingCurve = false;
                return true;
            }
            close.run();
            return true;
        }
        if (k == 102 || k == 103) {
            enter((tab + (k == 102 ? 2 : 1)) % 3);
            return true;
        }
        if (k == 23 || k == 96 || k == 66) {
            if (f instanceof Curve) {
                editingCurve = !editingCurve;
                return true;
            }
            if (f != null) f.performClick();
            return true;
        }
        if (k >= 19 && k <= 22) {
            if (f instanceof Curve && editingCurve) return f.onKeyDown(k, new KeyEvent(0, k));
            if (f instanceof SeekBar && (k == 21 || k == 22)) {
                f.onKeyDown(k, new KeyEvent(0, k));
                f.onKeyUp(k, new KeyEvent(1, k));
                return true;
            }
            if (f == null || f == this) {
                navFocus(rail.findViewWithTag("tab" + tab));
                if (k == 22) firstControl();
                return true;
            }
            if (collapsed && f.getTag() != null && f.getTag().toString().startsWith("tab")) {
                if (k == 19 || k == 20) {
                    tab = Math.max(0, Math.min(2, tab + (k == 20 ? 1 : -1)));
                    render();
                    post(() -> navFocus(rail.findViewWithTag("tab" + tab)));
                    return true;
                }
                if (k == 22) {
                    firstControl();
                    return true;
                }
            }
            if ((k == 19 || k == 20) && moveItem(f, k == 20 ? 1 : -1)) return true;
            int direction =
                    k == 19
                            ? View.FOCUS_UP
                            : k == 20
                                    ? View.FOCUS_DOWN
                                    : k == 21 ? View.FOCUS_LEFT : View.FOCUS_RIGHT;
            View next = f.focusSearch(direction);
            if (next != null) navFocus(next);
            return true;
        }
        return false;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean handled =
                (k >= 19 && k <= 23)
                        || k == 96
                        || k == 97
                        || k == 4
                        || k == 66
                        || k == 102
                        || k == 103;
        if (handled) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) control(k);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    Handler inputHandler = new Handler();
    int stickDirection = 0;
    Runnable repeatStick =
            new Runnable() {
                public void run() {
                    if (stickDirection != 0) {
                        control(stickDirection);
                        inputHandler.postDelayed(this, 100);
                    }
                }
            };

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            float x = e.getAxisValue(MotionEvent.AXIS_X), y = e.getAxisValue(MotionEvent.AXIS_Y);
            float rx = e.getAxisValue(MotionEvent.AXIS_Z), ry = e.getAxisValue(MotionEvent.AXIS_RZ);
            if (Math.max(Math.abs(rx), Math.abs(ry)) > Math.max(Math.abs(x), Math.abs(y))) {
                x = rx;
                y = ry;
            }
            float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X),
                    hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
            if (Math.abs(hx) > Math.abs(x)) x = hx;
            if (Math.abs(hy) > Math.abs(y)) y = hy;
            int d =
                    Math.max(Math.abs(x), Math.abs(y)) < .45f
                            ? 0
                            : Math.abs(x) > Math.abs(y) ? (x < 0 ? 21 : 22) : (y < 0 ? 19 : 20);
            if (d != stickDirection) {
                inputHandler.removeCallbacks(repeatStick);
                stickDirection = d;
                if (d != 0) {
                    control(d);
                    inputHandler.postDelayed(repeatStick, 350);
                }
            }
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            stickDirection = 0;
            inputHandler.removeCallbacks(repeatStick);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stickDirection = 0;
        inputHandler.removeCallbacks(repeatStick);
        super.onDetachedFromWindow();
    }

    final Handler fanHandler = new Handler();
    final Runnable fanUpdate =
            () -> {
                if (SidebarService.instance != null) SidebarService.instance.applyFan();
            };

    void scheduleFan() {
        fanHandler.removeCallbacks(fanUpdate);
        fanHandler.postDelayed(fanUpdate, 200);
    }

    class Curve extends View {
        Paint p = new Paint(3);
        int selected = 2;
        int[] ys = {30, 35, 40, 45, 50};

        Curve(Context c) {
            super(c);
            setTag("curve");
            focus(this);
            for (int i = 0; i < 5; i++)
                ys[i] =
                        Math.max(
                                30, Math.min(50, Integer.parseInt(value("curve" + i, "" + ys[i]))));
        }

        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight() - dp(20);
            p.setTextSize(dp(10));
            p.setStrokeWidth(dp(1));
            for (int n = 0; n <= 4; n++) {
                float y = 10 + h * n / 4;
                p.setColor(0xff45545a);
                canvas.drawLine(20, y, w - 10, y, p);
            }
            for (int i = 0; i < 5; i++) {
                float x = 20 + (w - 40) * i / 4, y = 10 + h * (1 - ys[i] / 100f);
                p.setColor(mint);
                if (i > 0)
                    canvas.drawLine(
                            20 + (w - 40) * (i - 1) / 4, 10 + h * (1 - ys[i - 1] / 100f), x, y, p);
                canvas.drawCircle(x, y, dp(i == selected ? 5 : 3), p);
                p.setColor(white);
                canvas.drawText("" + (40 + i * 10), x - 8, getHeight() - 2, p);
            }
            p.setColor(white);
            canvas.drawText(
                    (40 + selected * 10) + "°C / " + ys[selected] + "%", w / 2 - 30, dp(14), p);
        }

        public boolean onKeyDown(int k, KeyEvent e) {
            if (k == 21) selected = Math.max(0, selected - 1);
            else if (k == 22) selected = Math.min(4, selected + 1);
            else if (k == 19)
                ys[selected] = Math.min(selected == 4 ? 50 : ys[selected + 1], ys[selected] + 5);
            else if (k == 20)
                ys[selected] = Math.max(selected == 0 ? 30 : ys[selected - 1], ys[selected] - 5);
            else return super.onKeyDown(k, e);
            save("curve" + selected, "" + ys[selected]);
            scheduleFan();
            invalidate();
            return true;
        }

        public boolean onTouchEvent(android.view.MotionEvent e) {
            selected =
                    Math.max(0, Math.min(4, Math.round((e.getX() - 20) / (getWidth() - 40) * 4)));
            requestFocus();
            if (e.getAction() == MotionEvent.ACTION_MOVE) {
                int n = Math.round(100 * (1 - (e.getY() - 10) / (getHeight() - dp(20))));
                ys[selected] =
                        Math.max(
                                selected == 0 ? 30 : ys[selected - 1],
                                Math.min(selected == 4 ? 50 : ys[selected + 1], n));
                save("curve" + selected, "" + ys[selected]);
                scheduleFan();
            }
            invalidate();
            return true;
        }
    }
}
