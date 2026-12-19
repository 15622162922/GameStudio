package studio.handheld.sidebar;

import android.app.*;
import android.content.*;
import android.graphics.PixelFormat;
import android.hardware.*;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.Toast;
import java.time.Duration;

/** Owns only the interpolation endpoint and its output layer. Stop is idempotent. */
public final class FrameGeneration extends Service {
    public static volatile FrameGeneration instance;
    public static volatile SurfaceControl outputControl;
    public static volatile long session, rateRevision, rateChangedAt;
    public static volatile boolean running, paused;
    public static volatile int backend = 0, multiplier = 2, requestEpoch;
    public static volatile double processingMs = -1;
    public static volatile String status = "未启用", source = "";
    final Handler main = new Handler(Looper.getMainLooper());
    HandlerThread thread;
    Handler worker;
    volatile boolean stopped, outputReady;
    boolean initialized;
    volatile boolean reset = true;
    long frames, lastHeartbeat;
    int seenRevision = -1;
    SurfaceView output;
    WindowManager.LayoutParams outputParams;
    SharedCapture hub;
    ImageReader reader;
    Intent consent;
    final FrameLatency latency = new FrameLatency();
    private final FrameTimingPipe timings = new FrameTimingPipe();

    public IBinder onBind(Intent i) {
        return null;
    }

    public static void invalidateRate() {
        FrameGeneration f = instance;
        if (f != null) f.latency.reset(System.nanoTime());
        rateChangedAt = SystemClock.elapsedRealtime();
        rateRevision++;
    }

    public static void stop(Context c) {
        invalidateRate();
        requestEpoch++;
        running = false;
        paused = false;
        processingMs = -1;
        if (instance != null) {
            instance.stopped = true;
            instance.stopSelf();
        } else c.stopService(new Intent(c, FrameGeneration.class));
        FrameSession.stopped();
    }

    public static void pause(boolean value) {
        FrameSession.pause("sidebar", value);
        UpscaleSession.pause("sidebar", value);
    }

    void updateVisibility() {
        if (output != null) {
            outputParams.alpha = running && !paused && outputReady ? 1 : 0;
            try {
                output.getContext()
                        .getSystemService(WindowManager.class)
                        .updateViewLayout(output, outputParams);
            } catch (Exception ignored) {
            }
        }
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            stop(this);
            return START_NOT_STICKY;
        }
        if (instance != null) return START_NOT_STICKY;
        if (intent.getIntExtra("epoch", -1) != requestEpoch || !FrameSession.enabled) {
            stopSelf();
            return START_NOT_STICKY;
        }
        instance = this;
        stopped = false;
        session = SystemClock.elapsedRealtimeNanos();
        invalidateRate();
        source = intent.getStringExtra("package");
        consent = intent;
        status = "启动中";
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(
                    new NotificationChannel(
                            "generation", "帧生成", NotificationManager.IMPORTANCE_LOW));
            PendingIntent quit =
                    PendingIntent.getService(
                            this,
                            1,
                            new Intent(this, FrameGeneration.class).setAction("stop"),
                            PendingIntent.FLAG_IMMUTABLE);
            startForeground(
                    31,
                    new Notification.Builder(this, "generation")
                            .setSmallIcon(R.drawable.ic_gamestudio_mono)
                            .setContentTitle(getString(R.string.app_name) + " · 帧生成")
                            .setContentText("正在采集游戏画面；息屏自动停止")
                            .addAction(new Notification.Action.Builder(null, "停止", quit).build())
                            .build(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            thread = new HandlerThread("sidebar-generation");
            thread.start();
            worker = new Handler(thread.getLooper());
            SidebarService s = SidebarService.instance;
            if (s == null || !s.interactive()) {
                fail("侧栏服务不可用");
                return START_NOT_STICKY;
            }
            FrameSession.pause("sidebar", s.isPanelVisible());
            output = new SurfaceView(s);
            output.setZOrderOnTop(true);
            output.getHolder().setFormat(PixelFormat.RGBA_8888);
            output.getHolder()
                    .addCallback(
                            new SurfaceHolder.Callback() {
                                public void surfaceChanged(
                                        SurfaceHolder h, int f, int w, int height) {
                                    FrameSession.outputWidth = w;
                                    FrameSession.outputHeight = height;
                                    FrameSession.changed();
                                }

                                public void surfaceCreated(SurfaceHolder h) {
                                    outputControl = output.getSurfaceControl();
                                    worker.post(() -> initialize(h.getSurface()));
                                }

                                public void surfaceDestroyed(SurfaceHolder h) {
                                    outputControl = null;
                                    if (!stopped) fail("输出图层已销毁");
                                }
                            });
            outputParams =
                    new WindowManager.LayoutParams(
                            -1,
                            -1,
                            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                            PixelFormat.TRANSLUCENT);
            outputParams.setTitle("Sidebar Frame Output");
            outputParams.alpha = 0;
            s.getSystemService(WindowManager.class).addView(output, outputParams);
            s.refreshHud();
            main.postDelayed(
                    () -> {
                        if (!running && !stopped) fail("启动超时");
                    },
                    12000);
        } catch (Throwable e) {
            fail("创建输出失败: " + e.getMessage());
        }
        return START_NOT_STICKY;
    }

    EngineLoader.Gpu gpu;
    java.io.File engineDir;

    String outputLog() throws Exception {
        if (getSharedPreferences("diagnostics", 0).getBoolean("captureTiming", false))
            return new java.io.File(engineDir, "generation-output.tsv").getAbsolutePath();
        try {
            return timings.open(engineDir, latency);
        } catch (Exception e) {
            android.util.Log.w("OdinLatency", "No native timestamps", e);
        }
        java.io.File sink = new java.io.File(engineDir, "generation-output-sink.tsv");
        if (!sink.exists()) android.system.Os.symlink("/dev/null", sink.getAbsolutePath());
        return sink.getAbsolutePath();
    }

    void initialize(Surface surface) {
        try {
            if (stopped) return;
            org.json.JSONObject reply =
                    ShellBridge.request(DeviceTasks.command("fg-prepare").put("package", source));
            if (!reply.optBoolean("ok")) throw new IllegalStateException(reply.optString("error"));
            if (stopped) return;
            hub = SharedCapture.acquire(this, consent, "framegen");
            consent = null;
            if (FrameCompute.gpu()) startGpu();
            if (stopped) return;
            android.graphics.Rect bounds =
                    getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
            FrameSession.inputWidth = bounds.width();
            FrameSession.inputHeight = bounds.height();
            reader =
                    ImageReader.newInstance(
                            bounds.width(),
                            bounds.height(),
                            PixelFormat.RGBA_8888,
                            3,
                            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE);
            reader.setOnImageAvailableListener(this::consume, worker);
            hub.attachFramegen(reader.getSurface(), surface);
            if (stopped) return;
            lastHeartbeat = SystemClock.elapsedRealtime();
            running = true;
            UpscaleService us = UpscaleService.instance;
            if (us != null) main.post(us::visibility);
            FrameSession.running();
            main.post(this::heartbeat);
        } catch (Throwable e) {
            fail("补帧启动失败: " + e.getMessage());
        }
    }

    void heartbeat() {
        if (stopped) return;
        SidebarService s = SidebarService.instance;
        if (s == null || !s.interactive()) {
            fail("息屏或侧栏服务退出");
            return;
        }
        DeviceTasks.run(
                this,
                DeviceTasks.command("fg-heartbeat"),
                r -> {
                    if (stopped) return;
                    if (!r.optBoolean("ok")) {
                        fail("辅助服务失联");
                        return;
                    }
                    lastHeartbeat = SystemClock.elapsedRealtime();
                    main.postDelayed(this::heartbeat, 1000);
                });
    }

    private void startGpu() throws Exception {
        if (initialized) return;
        engineDir = EngineLoader.pack(this, studio.handheld.sidebar.plugins.EnginePacks.VISUAL);
        gpu = EngineLoader.gpu(this);
        String init = gpu.start(hub.nativeInput(), outputLog());
        initialized = true;
        if (init.startsWith("ERROR")) throw new IllegalStateException(init);
    }

    void releaseGpu() {
        if (!initialized) return;
        try {
            gpu.stop();
        } catch (Throwable t) {
            fail("GPU 补帧关闭失败");
        } finally {
            initialized = false;
            reset = true;
            timings.close();
        }
    }

    void consume(ImageReader images) {
        if (stopped) return;
        if (Build.VERSION.SDK_INT < 33) {
            fail("此补帧通道需要 Android 13 或更新版本");
            return;
        }
        try (Image image = images.acquireLatestImage()) {
            if (image == null) return;
            if (SystemClock.elapsedRealtime() - lastHeartbeat > 6000)
                throw new IllegalStateException("辅助心跳超时");
            if (paused || !FrameCompute.gpu()) {
                reset = true;
                return;
            }
            startGpu();
            int cfg = FrameSession.configuration(), revision = FrameSession.revision;
            if (seenRevision != revision) {
                reset = true;
                seenRevision = revision;
            }
            long now = System.nanoTime();
            try (SyncFence fence = image.getFence()) {
                if (!fence.await(Duration.ofMillis(500))) throw new IllegalStateException("图像同步超时");
            }
            long ready = System.nanoTime();
            String result;
            try (HardwareBuffer buffer = image.getHardwareBuffer()) {
                result =
                        gpu.frame(
                                buffer,
                                cfg % 10,
                                reset,
                                image.getTimestamp(),
                                now,
                                ready,
                                ++frames,
                                cfg / 10);
            }
            if (stopped) return;
            processingMs = (System.nanoTime() - ready) / 1e6;
            if (result.startsWith("ERROR")) throw new IllegalStateException(result);
            reset = false;
        } catch (Throwable e) {
            fail("补帧运行失败: " + e.getMessage());
        }
    }

    void fail(String reason) {
        if (stopped) return;
        status = reason;
        FrameSession.failed(reason);
        try (java.io.FileWriter log =
                new java.io.FileWriter(
                        new java.io.File(getFilesDir(), "generation-status.txt"), true)) {
            log.write(SystemClock.elapsedRealtime() + " " + reason + "\n");
        } catch (Exception ignored) {
        }
        android.util.Log.w("SidebarGeneration", reason);
        stopped = true;
        running = false;
        main.post(
                () -> {
                    Toast.makeText(this, reason, Toast.LENGTH_LONG).show();
                    stopSelf();
                });
    }

    public void onTaskRemoved(Intent rootIntent) {
        FrameSession.stop(this);
        super.onTaskRemoved(rootIntent);
    }

    public void onDestroy() {
        invalidateRate();
        stopped = true;
        running = false;
        processingMs = -1;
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
                    if (hub != null) hub.detach("framegen");
                    try {
                        if (reader != null) reader.close();
                    } catch (Throwable e) {
                        android.util.Log.e("SidebarGeneration", "reader", e);
                    }
                    try {
                        releaseGpu();
                    } catch (Throwable e) {
                        android.util.Log.e("SidebarGeneration", "native", e);
                    }
                    timings.close();
                    if (hub != null) hub.release("framegen");
                    try {
                        ShellBridge.request(DeviceTasks.command("fg-stop"));
                    } catch (Exception e) {
                        android.util.Log.e("SidebarGeneration", "辅助租约等待清理", e);
                    }
                    if (thread != null) thread.quitSafely();
                    main.post(
                            () -> {
                                if (instance == this) instance = null;
                                FrameSession.changed();
                            });
                };
        if (worker != null) worker.post(cleanup);
        else new Thread(cleanup, "generation-cleanup").start();
        FrameSession.stopped();
        super.onDestroy();
    }
}
