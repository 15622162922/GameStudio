package studio.handheld.sidebar;

import android.accessibilityservice.*;
import android.view.accessibility.*;
import android.view.*;
import android.os.*;
import android.graphics.PixelFormat;
import android.content.*;
import android.app.KeyguardManager;

public class SidebarService extends AccessibilityService {
    public static SidebarService instance;
    SidebarHost consoleHost;

    public void toggleConsole() {
        toggle();
    }

    public boolean isPanelVisible() {
        return panel != null || (consoleHost != null && consoleHost.isOpen());
    }

    HudOverlay hud;
    public String actualForeground = "";
    public boolean transientActivity;
    String foreground = "";
    SidebarView panel;
    Handler handler = new Handler();
    boolean held = false, screenActive = true;
    int device = -1, profileEpoch = 0;
    WindowManager.LayoutParams params;
    android.animation.ValueAnimator backdrop;
    boolean registered;
    final java.util.ArrayList<SidebarView> closing = new java.util.ArrayList<>();
    final BroadcastReceiver screen =
            new BroadcastReceiver() {
                public void onReceive(Context c, Intent i) {
                    if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                        screenActive = false;
                        handler.removeCallbacks(open);
                        held = false;
                        device = -1;
                        profileEpoch++;
                        FrameGeneration.stop(thisContext());
                        releaseFan();
                        closeNow();
                        if (hud != null) hud.stop();
                    } else {
                        screenActive = interactive();
                        if (screenActive) {
                            refreshHud();
                            applyProfile(foreground);
                        }
                    }
                }
            };

    Context thisContext() {
        return this;
    }

    boolean interactive() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    protected void onServiceConnected() {
        instance = this;
        studio.handheld.sidebar.console.AccessPolicy.recordConnection(this);
        try {
            consoleHost =
                    (SidebarHost)
                            Class.forName("studio.handheld.sidebar.console.ConsoleOverlayHost")
                                    .getConstructor(SidebarService.class)
                                    .newInstance(this);
        } catch (ReflectiveOperationException ignored) {
        }
        screenActive = interactive();
        hud = new HudOverlay(this);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, f, Context.RECEIVER_NOT_EXPORTED);
        registered = true;
        if (consoleHost != null)
            studio.handheld.sidebar.plugins.PackageRuntime.get(this).getCore().attach(this);
        refreshHud();
        handler.post(hardwareHeartbeat);
    }

    public void refreshHud() {
        if (consoleHost != null) {
            studio.handheld.sidebar.plugins.PackageRuntime.get(this)
                    .getCore()
                    .screen(interactive());
            return;
        }
        if (hud != null) {
            if (interactive()) hud.refresh();
            else hud.stop();
        }
    }

    Runnable open =
            () -> {
                held = true;
                if (interactive()) toggle();
            };

    // Window events also come from foreign floating Views. Only manifest Activities
    // identify a foreground-app change; overlays must not replace the profile target.
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getPackageName() == null
                || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || !interactive()) return;
        String p = e.getPackageName().toString();
        String cls = e.getClassName() == null ? null : e.getClassName().toString();
        if (cls == null) return;
        try {
            getPackageManager().getActivityInfo(new ComponentName(p, cls), 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            return;
        }
        transientActivity = CaptureForeground.transientUi(p, cls);
        if (!transientActivity) actualForeground = p;
        UpscaleSession.foreground(this, p, cls);
        FrameSession.foreground(this, p, cls);
        if (isPanelVisible()) return;
        if (p.equals(getPackageName())
                || p.startsWith("com.android.")
                || p.equals("android")
                || p.startsWith("com.odin.")) return;
        if (!foreground.equals(p)) {
            foreground = p;
            refreshHud();
            applyProfile(p);
        }
    }

    public void applyProfile(String app) {
        if (consoleHost != null) {
            studio.handheld.sidebar.plugins.PackageRuntime.get(this).getCore().foreground(app);
            return;
        }
        refreshHud();
        if (!interactive()) return;
        applyFan();
        android.content.SharedPreferences prefs = getSharedPreferences("profiles", 0);
        String prefix = prefs.getBoolean(app + ".independent", false) ? app : "global";
        if (!prefs.contains(prefix + ".fps")) return;
        String value = prefs.getString(prefix + ".fps", "不限制");
        int fps;
        try {
            fps = value.equals("不限制") ? 0 : Integer.parseInt(value);
        } catch (Exception e) {
            return;
        }
        if (fps != 0 && fps != 30 && fps != 60 && fps != 120) return;
        final int epoch = ++profileEpoch;
        try {
            DeviceAdapter.create(this)
                    .execute(
                            DeviceTasks.command("fps").put("package", app).put("value", fps),
                            r -> {
                                if (epoch == profileEpoch && !r.optBoolean("ok"))
                                    android.util.Log.w("SidebarProfile", r.optString("error"));
                            });
        } catch (Exception e) {
            android.util.Log.w("SidebarProfile", "Profile apply failed", e);
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (consoleHost != null) consoleHost.trimMemory();
    }

    public void onInterrupt() {
        closeNow();
    }

    public void onDestroy() {
        if (consoleHost != null)
            studio.handheld.sidebar.plugins.PackageRuntime.get(this).getCore().detach();
        profileEpoch++;
        FrameGeneration.stop(this);
        releaseFan();
        if (registered) unregisterReceiver(screen);
        registered = false;
        if (hud != null) hud.stop();
        handler.removeCallbacksAndMessages(null);
        closeNow();
        if (consoleHost != null) consoleHost.destroy();
        instance = null;
        super.onDestroy();
    }

    protected boolean onKeyEvent(KeyEvent e) {
        if (consoleHost != null && consoleHost.awaitingCaptureConsent()) return false;
        if (e.getDevice() != null && "Odin Plugin Gamepad".equals(e.getDevice().getName()))
            return false;
        if (studio.handheld.sidebar.console.PadRecorder.INSTANCE.getActive()) {
            // Android normally reserves HOME. Capture controller navigation keys here
            // while the explicit macro recording UI owns focus, never from a phone keyboard.
            if (e.getKeyCode() == KeyEvent.KEYCODE_HOME || e.getKeyCode() == KeyEvent.KEYCODE_BACK)
                return studio.handheld.sidebar.console.PadRecorder.INSTANCE.captureNavigation(e);
            return false;
        }
        if (consoleHost != null
                && studio.handheld.sidebar.plugins.PackageRuntime.get(this)
                        .getCore()
                        .getPeripherals()
                        .getGamepad()
                        .key(e)) return true;
        if (interactive() && RecorderSession.key(e)) return true;
        if (!DeviceAdapter.create(this).isMenuKey(e) || !interactive()) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) {
                held = false;
                device = e.getDeviceId();
                handler.postDelayed(open, 600);
            }
            return true;
        }
        if (e.getDeviceId() != device) return false;
        handler.removeCallbacks(open);
        if (!held) {
            if (consoleHost != null && consoleHost.isOpen()) {
                consoleHost.control(KeyEvent.KEYCODE_BACK);
                return true;
            }
            if (panel != null) panel.control(KeyEvent.KEYCODE_BACK);
            else performGlobalAction(GLOBAL_ACTION_BACK);
        }
        return true;
    }

    final Runnable hardwareHeartbeat =
            new Runnable() {
                public void run() {
                    if (instance != SidebarService.this || consoleHost != null) return;
                    if (!interactive()) {
                        handler.postDelayed(this, 2000);
                        return;
                    }
                    DeviceAdapter.create(SidebarService.this)
                            .execute(
                                    DeviceTasks.command("heartbeat"),
                                    r -> {
                                        if (instance == SidebarService.this)
                                            handler.postDelayed(this, 2000);
                                    });
                }
            };

    void releaseFan() {
        if (consoleHost != null) {
            studio.handheld.sidebar.plugins.PackageRuntime.get(this).getCore().screen(false);
            return;
        }
        DeviceAdapter.create(this)
                .execute(
                        DeviceTasks.command("fan"),
                        r -> {
                            if (!r.optBoolean("ok"))
                                android.util.Log.w("SidebarFan", r.optString("error"));
                        });
    }

    void applyFan() {
        if (!interactive()) return;
        android.content.SharedPreferences p = getSharedPreferences("profiles", 0);
        String prefix = p.getBoolean(foreground + ".independent", false) ? foreground : "global";
        boolean enabled = p.getString(prefix + ".fan", "原厂自动").equals("自定义曲线");
        try {
            org.json.JSONArray points = new org.json.JSONArray();
            int[] defaults = {30, 35, 40, 45, 50};
            for (int i = 0; i < 5; i++)
                points.put(Integer.parseInt(p.getString(prefix + ".curve" + i, "" + defaults[i])));
            DeviceAdapter.create(this)
                    .execute(
                            DeviceTasks.command("fan")
                                    .put("enabled", enabled)
                                    .put("points", points),
                            r -> {
                                if (!r.optBoolean("ok")) DeviceTasks.error(this, r);
                            });
        } catch (Exception e) {
            android.util.Log.w("SidebarFan", "曲线参数无效", e);
        }
    }

    void toggle() {
        if (consoleHost != null) {
            if (interactive()) consoleHost.toggle();
            return;
        }
        if (panel != null) {
            close();
            return;
        }
        if (!interactive()) return;
        FrameGeneration.pause(true);
        WindowManager wm = getSystemService(WindowManager.class);
        panel = new SidebarView(this, foreground, true, () -> close());
        params =
                new WindowManager.LayoutParams(
                        -1,
                        -1,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                                | WindowManager.LayoutParams.FLAG_DIM_BEHIND
                                | WindowManager.LayoutParams.FLAG_BLUR_BEHIND,
                        PixelFormat.TRANSLUCENT);
        params.dimAmount = 0;
        params.setBlurBehindRadius(0);
        wm.addView(panel, params);
        refreshHud();
        panel.animateIn();
        animateBackdrop(panel, 0, 1);
    }

    void animateBackdrop(SidebarView view, float from, float to) {
        if (backdrop != null) backdrop.cancel();
        WindowManager.LayoutParams lp = params;
        backdrop = android.animation.ValueAnimator.ofFloat(from, to);
        backdrop.setDuration(300);
        backdrop.addUpdateListener(
                a -> {
                    if (!view.isAttachedToWindow()) return;
                    float v = (Float) a.getAnimatedValue();
                    lp.dimAmount = .2f * v;
                    lp.setBlurBehindRadius(Math.round(24 * v));
                    try {
                        getSystemService(WindowManager.class).updateViewLayout(view, lp);
                    } catch (IllegalArgumentException ignored) {
                    }
                });
        backdrop.start();
    }

    void close() {
        if (panel == null) return;
        SidebarView old = panel;
        panel = null;
        closing.add(old);
        old.setEnabled(false);
        animateBackdrop(old, 1, 0);
        old.animateOut(
                () -> {
                    closing.remove(old);
                    if (panel == null) FrameGeneration.pause(false);
                    try {
                        getSystemService(WindowManager.class).removeView(old);
                    } catch (IllegalArgumentException ignored) {
                    }
                });
    }

    void closeNow() {
        if (consoleHost != null) consoleHost.closeNow();
        if (backdrop != null) backdrop.cancel();
        for (SidebarView v : new java.util.ArrayList<>(closing)) {
            v.shell.animate().cancel();
            try {
                getSystemService(WindowManager.class).removeViewImmediate(v);
            } catch (IllegalArgumentException ignored) {
            }
        }
        closing.clear();
        if (panel != null) {
            SidebarView old = panel;
            panel = null;
            old.animate().cancel();
            try {
                getSystemService(WindowManager.class).removeViewImmediate(old);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }
}
