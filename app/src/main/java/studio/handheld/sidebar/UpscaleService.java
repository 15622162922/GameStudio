package studio.handheld.sidebar;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import org.json.*;

/** Owns the scaling pass and its shell lease. EGL belongs to the shared session. */
public final class UpscaleService extends Service {
    public static volatile UpscaleService instance;
    public static volatile SurfaceControl outputControl;
    final Handler main = new Handler(Looper.getMainLooper());
    HandlerThread thread;
    Handler worker;
    public volatile boolean stopped;
    private Intent consent;
    private SharedCapture hub;
    SurfaceView output;
    WindowManager.LayoutParams params;
    volatile UpscaleRenderer renderer;
    private Surface surface;
    private volatile long count, sampleAt, heartbeatAt;
    private int ow, oh, iw, ih;

    public IBinder onBind(Intent i) {
        return null;
    }

    public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || "stop".equals(i.getAction())) {
            UpscaleSession.stop(this);
            return START_NOT_STICKY;
        }
        if (instance != null) return START_NOT_STICKY;
        if (i.getIntExtra("epoch", -1) != UpscaleSession.epoch || !UpscaleSession.enabled) {
            stopSelf();
            return START_NOT_STICKY;
        }
        instance = this;
        consent = i;
        UpscaleSession.phase = "starting";
        UpscaleSession.changed();
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(
                    new NotificationChannel("upscale", "空间超分", NotificationManager.IMPORTANCE_LOW));
            PendingIntent quit =
                    PendingIntent.getService(
                            this,
                            32,
                            new Intent(this, UpscaleService.class).setAction("stop"),
                            PendingIntent.FLAG_IMMUTABLE);
            startForeground(
                    32,
                    new Notification.Builder(this, "upscale")
                            .setSmallIcon(R.drawable.ic_gamestudio_mono)
                            .setContentTitle(getString(R.string.app_name) + " · 空间超分")
                            .setContentText("采集画面增强；停止后恢复分辨率配置")
                            .addAction(new Notification.Action.Builder(null, "停止", quit).build())
                            .build(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            SidebarService s = SidebarService.instance;
            if (s == null || !s.interactive()) throw new IllegalStateException("侧栏服务不可用");
            thread = new HandlerThread("odin-upscale-gl");
            thread.start();
            worker = new Handler(thread.getLooper());
            Rect b = getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
            ow = b.width();
            oh = b.height();
            UpscaleSession.outputWidth = ow;
            UpscaleSession.outputHeight = oh;
            UpscaleSession.pause("sidebar", s.isPanelVisible());
            output = new SurfaceView(s);
            output.setZOrderOnTop(true);
            output.getHolder().setFormat(PixelFormat.RGBA_8888);
            output.getHolder()
                    .addCallback(
                            new SurfaceHolder.Callback() {
                                public void surfaceCreated(SurfaceHolder h) {
                                    outputControl = output.getSurfaceControl();
                                    surface = h.getSurface();
                                    worker.post(UpscaleService.this::initialize);
                                }

                                public void surfaceChanged(
                                        SurfaceHolder h, int f, int w, int height) {}

                                public void surfaceDestroyed(SurfaceHolder h) {
                                    outputControl = null;
                                    if (!stopped) fail("输出图层已销毁");
                                }
                            });
            params =
                    new WindowManager.LayoutParams(
                            -1,
                            -1,
                            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                            PixelFormat.TRANSLUCENT);
            params.setTitle("Odin Spatial Output");
            params.alpha = 0;
            s.getSystemService(WindowManager.class).addView(output, params);
            s.refreshHud();
            main.postDelayed(
                    () -> {
                        if (!stopped && UpscaleSession.phase.equals("starting")) fail("超分启动超时");
                    },
                    15000);
        } catch (Exception e) {
            fail(e.toString());
        }
        return START_NOT_STICKY;
    }

    private JSONObject shell(JSONObject c) throws Exception {
        JSONObject r = ShellBridge.request(c);
        if (!r.optBoolean("ok")) throw new IllegalStateException(r.optString("error"));
        return r;
    }

    private void initialize() {
        try {
            if (stopped) return;
            shell(DeviceTasks.command("upscale-exclude").put("package", UpscaleSession.source));
            JSONObject evidence = configuration();
            selectSize(evidence);
            hub = SharedCapture.acquire(this, consent, "upscale");
            consent = null;
            renderer = hub.attachUpscale(this, surface, iw, ih);
            if (stopped) return;
            sampleAt = SystemClock.elapsedRealtime();
            heartbeatAt = sampleAt;
            UpscaleSession.phase = UpscaleSession.paused ? "paused" : "running";
            UpscaleSession.changed();
            main.post(this::heartbeat);
            getSharedPreferences("upscale_diagnostics", 0)
                    .edit()
                    .putString("renderer", renderer.diagnostic)
                    .apply();
        } catch (Throwable e) {
            fail("超分启动失败: " + e.getMessage());
        }
    }

    private void selectSize(JSONObject evidence) {
        boolean verified = evidence.optBoolean("verified");
        double actual = verified ? evidence.optDouble("actualRatio", 1) : 1;
        UpscaleSession.actualRatio = actual;
        UpscaleSession.sourceVerified = verified;
        UpscaleInput input =
                new UpscaleInput(
                        ow,
                        oh,
                        UpscaleSession.inputMode,
                        UpscaleSession.manualHeight,
                        actual,
                        UpscaleSession.ratio());
        iw = input.width;
        ih = input.height;
        UpscaleSession.inputWidth = iw;
        UpscaleSession.inputHeight = ih;
        UpscaleSession.mode = input.effectiveMode;
        String label;
        switch (input.effectiveMode) {
            case "downscalePendingRestart":
                label = "系统降分待重开游戏";
                break;
            case "manualCapture":
                label = "手动采集 · 不修改游戏分辨率";
                break;
            case "spatialReconstruction":
                label = "低分重构";
                break;
            default:
                label = "同分辨率锐化";
        }
        UpscaleSession.status =
                UpscaleSession.paused && CaptureForeground.console() ? "待命 · 自行进入游戏生效" : label;
    }

    private JSONObject configuration() throws Exception {
        if (UpscaleSession.lowResolution && CaptureForeground.game(UpscaleSession.source))
            return shell(
                    DeviceTasks.command("upscale-prepare")
                            .put("package", UpscaleSession.source)
                            .put("ratio", UpscaleSession.ratio()));
        shell(DeviceTasks.command("upscale-downscale-off"));
        return shell(DeviceTasks.command("upscale-evidence").put("package", UpscaleSession.source));
    }

    private void resize(JSONObject evidence) throws Exception {
        int oldW = iw, oldH = ih;
        selectSize(evidence);
        if (renderer != null && (oldW != iw || oldH != ih)) {
            hub.resize(iw, ih);
            count = 0;
            sampleAt = SystemClock.elapsedRealtime();
            UpscaleSession.gpuMs = UpscaleSession.lastGpuMs = UpscaleSession.outputFps = -1;
        }
        UpscaleSession.changed();
    }

    void reconfigure() {
        if (worker == null || stopped) return;
        worker.post(
                () -> {
                    try {
                        if (!stopped) resize(configuration());
                    } catch (Exception e) {
                        fail("画面配置失败: " + e.getMessage());
                    }
                });
    }

    void frame() {
        if (stopped || renderer == null) return;
        try {
            if (SystemClock.elapsedRealtime() - heartbeatAt > 6500)
                throw new IllegalStateException("辅助心跳超时");
            UpscaleSession.gpuMs = renderer.gpuMs;
            if (renderer.gpuMs >= 0) {
                UpscaleSession.lastGpuMs = renderer.gpuMs;
                UpscaleSession.lastGpuSampleElapsedMs = SystemClock.elapsedRealtime();
            }
            count++;
            if (count == 2) main.post(this::visibility);
            long now = SystemClock.elapsedRealtime();
            if (now - sampleAt >= 1000) {
                UpscaleSession.outputFps = count * 1000.0 / (now - sampleAt);
                count = 0;
                sampleAt = now;
                UpscaleSession.changed();
            }
        } catch (Throwable e) {
            fail("超分运行失败: " + e.getMessage());
        }
    }

    void visibility() {
        if (output == null) return;
        FrameGeneration fg = FrameGeneration.instance;
        params.alpha =
                !stopped
                                && (fg == null
                                        || !fg.outputReady
                                        || !FrameGeneration.running
                                        || FrameGeneration.paused)
                                && !UpscaleSession.paused
                                && (UpscaleSession.phase.equals("running")
                                        || UpscaleSession.phase.equals("paused"))
                        ? 1
                        : 0;
        try {
            output.getContext()
                    .getSystemService(WindowManager.class)
                    .updateViewLayout(output, params);
        } catch (Exception ignored) {
        }
    }

    private int heartbeatCount;

    private void heartbeat() {
        if (stopped) return;
        SidebarService s = SidebarService.instance;
        if (s == null || !s.interactive()) {
            fail("息屏或侧栏服务退出");
            return;
        }
        DeviceTasks.run(
                this,
                DeviceTasks.command("upscale-heartbeat"),
                r -> {
                    if (stopped) return;
                    if (!r.optBoolean("ok")) {
                        fail("USB 辅助失联");
                        return;
                    }
                    heartbeatAt = SystemClock.elapsedRealtime();
                    // Recheck the visible surface for in-game changes. Manual capture never follows
                    // a game transform.
                    boolean probe =
                            "auto".equals(UpscaleSession.inputMode)
                                    && !UpscaleSession.paused
                                    && ++heartbeatCount % 6 == 0;
                    if (probe || r.optBoolean("verified"))
                        worker.post(
                                () -> {
                                    if (stopped || "manual".equals(UpscaleSession.inputMode))
                                        return;
                                    try {
                                        JSONObject evidence =
                                                probe
                                                        ? shell(
                                                                DeviceTasks.command(
                                                                                "upscale-evidence")
                                                                        .put(
                                                                                "package",
                                                                                UpscaleSession
                                                                                        .source))
                                                        : r;
                                        if (evidence.optBoolean("verified")
                                                && !stopped
                                                && (probe ? "auto" : "system")
                                                        .equals(UpscaleSession.inputMode)
                                                && (!UpscaleSession.sourceVerified
                                                        || Math.abs(
                                                                        evidence.optDouble(
                                                                                        "actualRatio",
                                                                                        1)
                                                                                - UpscaleSession
                                                                                        .actualRatio)
                                                                > .015)) resize(evidence);
                                    } catch (Exception e) {
                                        if (probe)
                                            android.util.Log.w(
                                                    "OdinUpscale", "Source size unavailable", e);
                                        else fail(e.toString());
                                    }
                                });
                    main.postDelayed(this::heartbeat, 1000);
                });
    }

    private void fail(String why) {
        if (stopped) return;
        android.util.Log.e("OdinUpscale", why);
        main.post(
                () -> {
                    if (!stopped) UpscaleSession.fail(this, why);
                });
    }

    public void onTaskRemoved(Intent i) {
        UpscaleSession.stop(this);
        super.onTaskRemoved(i);
    }

    public void onDestroy() {
        if (UpscaleSession.enabled) UpscaleSession.stop(this);
        stopped = true;
        main.removeCallbacksAndMessages(null);
        if (output != null) {
            try {
                output.getContext()
                        .getSystemService(WindowManager.class)
                        .removeViewImmediate(output);
            } catch (Exception ignored) {
            }
            output = null;
            outputControl = null;
        }
        Runnable cleanup =
                () -> {
                    if (hub != null) {
                        hub.detach("upscale");
                        hub.release("upscale");
                    }
                    renderer = null;
                    try {
                        shell(DeviceTasks.command("upscale-stop"));
                        if (!UpscaleSession.phase.equals("failed")) {
                            UpscaleSession.status =
                                    UpscaleSession.lowResolution ? "已停止 · 低分配置已清除" : "已停止";
                        }
                    } catch (Exception e) {
                        android.util.Log.e("OdinUpscale", "租约恢复等待 guardian", e);
                    }
                    if (thread != null) thread.quitSafely();
                    main.post(
                            () -> {
                                if (instance == this) instance = null;
                                UpscaleSession.cleaning = false;
                                UpscaleSession.changed();
                            });
                };
        if (worker != null) worker.post(cleanup);
        else new Thread(cleanup, "upscale-cleanup").start();
        super.onDestroy();
    }
}
