package studio.handheld.sidebar;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.Log;
import android.view.Surface;
import android.view.WindowManager;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * One consent result, one virtual display, one owner of all EGL objects. The three foreground
 * services only lease endpoints. A join carries an ID, never a copy of a consent Intent. No pixels
 * cross the plugin boundary.
 */
public final class SharedCapture {
    private static final String TAG = "OdinCapture";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile SharedCapture active;
    private final long id = SystemClock.elapsedRealtimeNanos();
    private final Context app;
    private final int width, height, dpi;
    private final HandlerThread thread =
            new HandlerThread("odin-shared-gpu", android.os.Process.THREAD_PRIORITY_DISPLAY);
    private final Handler gpu;
    final MediaProjection projection;
    private final Set<String> clients = new LinkedHashSet<>(); // class lock, workers only
    private volatile String[] attached = {};
    private volatile boolean revoked, closed;
    private VirtualDisplay display;
    private UpscaleRenderer renderer;
    private UpscaleRenderer.Sink spatial, interpolation, output, encoder;
    private UpscaleService scaleService;
    private MidpointPipeline midpoint;
    private int failedRevision = -1;
    private long lastOriginal;
    private volatile int inputWidth, inputHeight;
    private volatile long captured, scaled, generated, encodedOriginal, encodedEnhanced;
    private volatile String tap = "未录制";
    private long lastInput, lastGenerated, nextEncode;
    private int fps;
    private long lastOutputAt;
    private int revision = -1;
    private boolean lastScaled;
    private final Runnable flushStatic =
            () -> {
                if (!closed
                        && !revoked
                        && midpoint != null
                        && interpolating()
                        && revision == FrameSession.revision
                        && midpoint.prior() > 0
                        && midpoint.prior() != lastOriginal
                        && FrameGeneration.instance != null
                        && !FrameGeneration.instance.reset) {
                    try {
                        sendDirect(midpoint.latest(), midpoint.prior(), System.nanoTime());
                        midpoint.reset();
                        FrameCompute.active = midpoint.mode;
                        setPresented(true);
                    } catch (Throwable e) {
                        revoke("静帧输出失败 " + e);
                    }
                }
            };
    private final MediaProjection.Callback callback =
            new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    revoke("系统采集已结束");
                }
            };

    private SharedCapture(Context context, Intent grant) {
        app = context.getApplicationContext();
        Rect size = app.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
        inputWidth = width = size.width();
        inputHeight = height = size.height();
        dpi = app.getResources().getConfiguration().densityDpi;
        Intent data =
                Build.VERSION.SDK_INT >= 33
                        ? grant.getParcelableExtra("data", Intent.class)
                        : grant.getParcelableExtra("data");
        if (data == null) throw new IllegalStateException("共享采集已结束，请重新授权");
        projection =
                app.getSystemService(MediaProjectionManager.class)
                        .getMediaProjection(grant.getIntExtra("result", 0), data);
        if (projection == null) throw new IllegalStateException("采集授权无效");
        thread.start();
        gpu = new Handler(thread.getLooper());
    }

    public static long activeId() {
        SharedCapture c = active;
        return c == null || c.revoked || c.closed ? 0 : c.id;
    }

    static synchronized SharedCapture acquire(Context app, Intent intent, String client)
            throws Exception {
        long expected = intent.getLongExtra("sharedCapture", 0);
        SharedCapture c = active;
        if (c == null) {
            if (expected != 0) throw new IllegalStateException("采集已结束，请重新授权");
            c = new SharedCapture(app, intent);
            try {
                c.start();
            } catch (Exception e) {
                c.shutdown();
                throw e;
            }
            active = c;
        } else if (expected != c.id || c.revoked || c.closed) {
            throw new IllegalStateException("采集会话已变更，请重试");
        }
        if (!c.clients.add(client)) throw new IllegalStateException("重复的采集端");
        c.publishClients();
        return c;
    }

    private void start() throws Exception {
        projection.registerCallback(callback, MAIN);
        run(
                () -> {
                    renderer = new UpscaleRenderer(app, width, height, gpu, this::sourceFrame);
                    display =
                            projection.createVirtualDisplay(
                                    "Odin Shared Capture",
                                    width,
                                    height,
                                    dpi,
                                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                                    renderer.input,
                                    null,
                                    gpu);
                    if (display == null) throw new IllegalStateException("虚拟显示创建失败");
                    Log.i(TAG, "created " + id + " display=" + display.getDisplay().getDisplayId());
                });
    }

    // Never wait for GL from the UI, binder callbacks, or while holding a session lock.
    private interface Work {
        void execute() throws Exception;
    }

    private void run(Work action) throws Exception {
        FutureTask<Void> task =
                new FutureTask<>(
                        () -> {
                            action.execute();
                            return null;
                        });
        if (!gpu.post(task)) throw new IllegalStateException("GPU 会话已结束");
        try {
            task.get(8, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            task.cancel(false);
            revoke("GPU 操作超时");
            throw e;
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    private void publishClients() {
        attached = clients.toArray(new String[0]);
        Log.i(TAG, id + " clients=" + clients);
        MAIN.post(
                () -> {
                    FrameSession.changed();
                    UpscaleSession.changed();
                    RecorderSession.changed();
                });
    }

    static JSONObject snapshot() throws JSONException {
        SharedCapture c = active;
        if (c == null || c.closed)
            return new JSONObject().put("active", false).put("clients", new JSONArray());
        return new JSONObject()
                .put("active", !c.revoked)
                .put("sessionId", Long.toString(c.id))
                .put("clients", new JSONArray(Arrays.asList(c.attached)))
                .put("width", c.inputWidth)
                .put("height", c.inputHeight)
                .put("sourceFrames", c.captured)
                .put("scaledFrames", c.scaled)
                .put("generatedOutputFrames", c.generated)
                .put("recordingTap", c.tap)
                .put("recordedOriginal", c.encodedOriginal)
                .put("recordedEnhanced", c.encodedEnhanced);
    }

    UpscaleRenderer attachUpscale(UpscaleService service, Surface screen, int w, int h)
            throws Exception {
        run(
                () -> {
                    renderer.prepareUpscale(app);
                    spatial = renderer.new Sink(screen, width, height);
                    setSize(w, h);
                    scaleService = service;
                });
        return renderer;
    }

    private void setSize(int w, int h) {
        if (w == inputWidth && h == inputHeight) return;
        renderer.resize(w, h);
        display.resize(w, h, dpi);
        inputWidth = w;
        inputHeight = h;
        lastInput = 0;
        FrameGeneration fg = FrameGeneration.instance;
        if (interpolation != null && fg != null) {
            fg.reset = true;
            lastOutputAt = 0;
            FrameGeneration.invalidateRate();
        }
    }

    void resize(int w, int h) throws Exception {
        run(() -> setSize(w, h));
    }

    Surface nativeInput() throws Exception {
        Surface[] result = new Surface[1];
        run(
                () -> {
                    lastGenerated = lastOutputAt = 0;
                    renderer.releaseGenerated();
                    result[0] = renderer.generatedInput(gpu, this::generatedFrame);
                });
        return result[0];
    }

    void attachFramegen(Surface reader, Surface screen) throws Exception {
        run(
                () -> {
                    output = renderer.new Sink(screen, width, height);
                    interpolation = renderer.new Sink(reader, width, height);
                    refreshVisibility();
                });
    }

    void attachRecorder(Surface surface, int w, int h, int rate) throws Exception {
        run(
                () -> {
                    fps = rate;
                    nextEncode = encodedOriginal = encodedEnhanced = 0;
                    tap = "等待首帧";
                    encoder = renderer.new Sink(surface, w, h);
                });
    }

    private void refreshVisibility() {
        UpscaleService s = scaleService;
        if (s != null) s.main.post(s::visibility);
    }

    private boolean scaling() {
        return scaleService != null
                && !scaleService.stopped
                && UpscaleSession.enabled
                && !UpscaleSession.paused;
    }

    private boolean interpolating() {
        return interpolation != null && FrameGeneration.running && !FrameGeneration.paused;
    }

    private void sourceFrame() {
        if (closed || revoked) return;
        try {
            renderer.latch();
            long ts = renderer.texture.getTimestamp();
            if (ts == lastInput && captured > 0) return;
            lastInput = ts;
            captured++;
            boolean up = scaling(), fg = interpolating();
            boolean enhanced = RecorderSession.source.equals("强化后");
            if (encoder != null && (!enhanced || (!up && !fg))) record(false, false);
            if (up) {
                renderer.draw();
                scaled++;
                scaleService.frame();
            }
            if (fg) {
                if (lastScaled != up) {
                    FrameGeneration f = FrameGeneration.instance;
                    if (f != null) f.reset = true;
                    FrameGeneration.invalidateRate();
                    lastOutputAt = 0;
                    lastScaled = up;
                }
                if (revision != FrameSession.revision) {
                    revision = FrameSession.revision;
                    lastOutputAt = 0;
                }
                if (!FrameCompute.gpu()) {
                    try {
                        directFrame(up, ts);
                    } catch (Throwable e) {
                        Log.e(TAG, "Interpolation failed", e);
                        failedRevision = revision;
                        releaseMidpoint();
                        setPresented(false);
                        FrameCompute.unavailable(revision);
                    }
                } else {
                    releaseMidpoint();
                    interpolation.send(up, false, ts);
                }
                // Native shader startup or a backend change can take several seconds.
                // Keep the MP4 live on the last available processing stage meanwhile.
                if (System.nanoTime() - lastOutputAt > 250_000_000L) {
                    setPresented(false);
                    if (up) spatial.send(true, false, ts);
                    if (encoder != null && enhanced) record(up, false);
                }
            } else if (up) {
                spatial.send(true, false, ts);
                if (encoder != null && enhanced) record(true, false);
            }
        } catch (Throwable e) {
            revoke("画面分发失败 " + e);
        }
    }

    // Keep the preceding stage visible while the native backend is warming up.
    private void setPresented(boolean ready) {
        FrameGeneration f = FrameGeneration.instance;
        if (f == null || f.outputReady == ready) return;
        f.outputReady = ready;
        f.main.post(f::updateVisibility);
        refreshVisibility();
        FrameSession.changed();
    }

    private void generatedFrame() {
        if (closed || revoked) return;
        try {
            long ts = renderer.latchGenerated();
            if (!interpolating() || !FrameCompute.gpu() || (ts != 0 && ts == lastGenerated)) return;
            lastGenerated = ts;
            long desiredNs = System.nanoTime();
            output.send(false, true, desiredNs);
            FrameCompute.active = "GPU";
            FrameGeneration fg = FrameGeneration.instance;
            if (fg != null && !fg.stopped) fg.latency.submitted(ts, desiredNs);
            setPresented(true);
            lastOutputAt = System.nanoTime();
            generated++;
            if (encoder != null && RecorderSession.source.equals("强化后")) record(false, true);
        } catch (Throwable e) {
            revoke("补帧输出失败 " + e);
        }
    }

    static void resetInterpolation() {
        SharedCapture c = active;
        FrameGeneration f = FrameGeneration.instance;
        if (c == null || f == null || f.stopped || f.worker == null) return;
        f.reset = true;
        if (!FrameCompute.gpu())
            f.worker.post(
                    () -> {
                        if (!f.stopped && !FrameCompute.gpu()) f.releaseGpu();
                    });
        c.gpu.post(
                () -> {
                    if (!c.closed
                            && !c.revoked
                            && c.midpoint != null
                            && !c.midpoint.mode.equals(FrameCompute.mode)) c.releaseMidpoint();
                });
    }

    private void releaseMidpoint() {
        if (midpoint == null) return;
        gpu.removeCallbacks(flushStatic);
        midpoint.close();
        midpoint = null;
        lastOriginal = 0;
    }

    private void directFrame(boolean up, long ts) throws Exception {
        FrameGeneration fg = FrameGeneration.instance;
        String mode = FrameCompute.mode;
        if (fg == null
                || fg.stopped
                || failedRevision == revision
                || revision != FrameSession.revision
                || "GPU".equals(mode)) return;
        if (midpoint == null || !mode.equals(midpoint.mode)) {
            releaseMidpoint();
            fg.worker.post(
                    () -> {
                        if (!fg.stopped && !FrameCompute.gpu()) fg.releaseGpu();
                    });
            midpoint = new MidpointPipeline(app, renderer, mode, width, height);
        }
        if (fg.reset) {
            midpoint.reset();
            fg.reset = false;
        }
        int epoch = revision;
        midpoint.submit(
                gpu,
                up,
                ts,
                (texture, original, desired) -> {
                    if (closed
                            || revoked
                            || !interpolating()
                            || fg.stopped
                            || fg.reset
                            || FrameSession.revision != epoch) return;
                    try {
                        sendDirect(texture, original, desired);
                        FrameCompute.active = mode;
                        setPresented(true);
                    } catch (Throwable t) {
                        revoke("补帧输出失败 " + t);
                    }
                });
        gpu.removeCallbacks(flushStatic);
        gpu.postDelayed(flushStatic, 110);
    }

    private void sendDirect(int texture, long originalNs, long desired) {
        output.sendTexture(texture, desired);
        FrameGeneration fg = FrameGeneration.instance;
        if (originalNs != 0 && fg != null) {
            fg.latency.direct(originalNs, desired);
            lastOriginal = originalNs;
        }
        lastOutputAt = System.nanoTime();
        generated++;
        if (encoder != null && RecorderSession.source.equals("强化后"))
            record(false, true, texture, desired);
    }

    private void record(boolean up, boolean fg) {
        record(up, fg, 0, System.nanoTime());
    }

    private void record(boolean up, boolean fg, int texture, long now) {
        // Both producer clocks are independent. Keep one monotonic MP4 timeline
        // even if the final pass changes or enters standby mid-recording.
        long interval = 1_000_000_000L / fps;
        if (now + interval / 5 < nextEncode) return;
        nextEncode = Math.max(nextEncode + interval, now + interval * 3 / 4);
        try {
            if (texture != 0) encoder.sendTexture(texture, now);
            else encoder.send(up, fg, now);
            if (up || fg) encodedEnhanced++;
            else encodedOriginal++;
            tap = fg ? (scaling() ? "超分 + 补帧" : "补帧") : up ? "超分" : "原始";
        } catch (RuntimeException e) {
            encoder.close();
            encoder = null;
            RecorderService s = RecorderService.instance;
            if (s != null) s.requestStop("编码输入已断开");
            Log.e(TAG, "Encoder detached", e);
        }
    }

    void detach(String client) {
        try {
            run(
                    () -> {
                        switch (client) {
                            case "framegen":
                                releaseMidpoint();
                                if (interpolation != null) interpolation.close();
                                if (output != null) output.close();
                                interpolation = output = null;
                                refreshVisibility();
                                break;
                            case "upscale":
                                scaleService = null;
                                if (spatial != null) spatial.close();
                                spatial = null;
                                renderer.releaseScaleBuffers();
                                setSize(width, height);
                                break;
                            case "recorder":
                                if (encoder != null) encoder.close();
                                encoder = null;
                                tap = "未录制";
                                break;
                            default:
                                throw new IllegalArgumentException(client);
                        }
                    });
        } catch (Exception e) {
            revoke("采集端断开异常 " + e);
        }
    }

    void release(String client) {
        synchronized (SharedCapture.class) {
            if (!clients.remove(client)) return;
            if ("framegen".equals(client)) {
                try {
                    run(renderer::releaseGenerated);
                } catch (Exception e) {
                    revoke(e.toString());
                }
            }
            if (clients.isEmpty()) {
                shutdown();
                if (active == this) active = null;
            }
            publishClients();
        }
    }

    private void revoke(String reason) {
        if (closed || revoked) return;
        revoked = true;
        Log.w(TAG, reason);
        MAIN.post(
                () -> {
                    if (active != this || closed) return;
                    if (FrameSession.enabled) FrameSession.fail(app, reason);
                    if (UpscaleSession.enabled) UpscaleSession.fail(app, reason);
                    if (RecorderSession.busy()) RecorderSession.stop(app);
                });
    }

    private void shutdown() {
        closed = true;
        try {
            projection.unregisterCallback(callback);
        } catch (RuntimeException e) {
            Log.w(TAG, "unregister", e);
        }
        try {
            if (display != null) display.release();
        } catch (RuntimeException e) {
            Log.w(TAG, "display", e);
        }
        try {
            projection.stop();
        } catch (RuntimeException e) {
            Log.w(TAG, "projection", e);
        }
        gpu.post(
                () -> {
                    if (renderer != null) renderer.close();
                });
        thread.quitSafely();
        Log.i(TAG, "released " + id);
    }
}
