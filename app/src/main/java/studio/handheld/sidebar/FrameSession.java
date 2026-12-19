package studio.handheld.sidebar;

import android.content.*;
import android.os.*;
import org.json.*;
import java.util.*;

/** Public lifecycle facade shared by all bus clients and both sidebar hosts. */
public final class FrameSession {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Set<String> reasons = new LinkedHashSet<>();
    public static volatile Runnable listener;
    public static volatile boolean enabled;
    public static volatile String phase = "idle", consent = "required", error = "";
    public static volatile int inputWidth, inputHeight, outputWidth, outputHeight, revision;

    public static void changed() {
        Runnable l = listener;
        if (l != null) main.post(l);
    }

    // Called on the telemetry worker. Keep the raw per-swap pairs off the public bus.
    public static JSONObject latencySample(JSONArray pairs) throws JSONException {
        FrameGeneration fg = FrameGeneration.instance;
        if (fg == null
                || !fg.outputReady
                || !FrameGeneration.running
                || FrameGeneration.paused
                || pairs == null
                || pairs.length() > 512) return null;
        long[] timestamps = new long[pairs.length()];
        for (int i = 0; i < timestamps.length; i++) timestamps[i] = pairs.optLong(i, 0);
        FrameLatency.Stats stats = fg.latency.measure(timestamps, System.nanoTime());
        if (stats == null) return null;
        return new JSONObject()
                .put("medianMs", stats.medianMs)
                .put("p95Ms", stats.p95Ms)
                .put("count", stats.count)
                .put("lastNs", stats.lastNs);
    }

    public static synchronized JSONObject snapshot() {
        try {
            FrameGeneration current = FrameGeneration.instance;
            return new JSONObject()
                    .put(
                            "outputReady",
                            current != null
                                    && current.outputReady
                                    && FrameGeneration.running
                                    && !FrameGeneration.paused)
                    .put("capture", SharedCapture.snapshot())
                    .put("enabled", enabled)
                    .put("state", phase)
                    .put("running", FrameGeneration.running)
                    .put("paused", FrameGeneration.paused)
                    .put("compute", FrameCompute.mode)
                    .put("supportedCompute", FrameCompute.supported())
                    .put(
                            "activeCompute",
                            current != null
                                            && current.outputReady
                                            && FrameGeneration.running
                                            && !FrameGeneration.paused
                                            && !FrameCompute.active.isEmpty()
                                    ? FrameCompute.active
                                    : JSONObject.NULL)
                    .put(
                            "interpolator",
                            FrameCompute.gpu()
                                    ? (FrameGeneration.backend == 0 ? "WFG" : "LSFG")
                                    : "SymmetricMatch13-v2")
                    .put("motionSize", FrameCompute.gpu() ? JSONObject.NULL : "960x540")
                    .put(
                            "midpointSize",
                            FrameCompute.gpu()
                                    ? JSONObject.NULL
                                    : FrameCompute.mode.equals("NPU") ? "960x540" : "display")
                    .put(
                            "reconstruction",
                            FrameCompute.gpu()
                                    ? JSONObject.NULL
                                    : FrameCompute.mode.equals("NPU")
                                            ? "phase4-luma"
                                            : "fullSizeWarp")
                    .put("cameraAlignment", FrameCompute.gpu() ? JSONObject.NULL : "GLES")
                    .put("staticDetailProtection", !FrameCompute.gpu())
                    .put(
                            "inferenceMs",
                            FrameCompute.inferenceMs >= 0
                                            && FrameGeneration.running
                                            && !FrameGeneration.paused
                                    ? FrameCompute.inferenceMs
                                    : JSONObject.NULL)
                    .put("backend", FrameGeneration.backend == 0 ? "WFG" : "LSFG")
                    .put("multiplier", FrameGeneration.multiplier)
                    .put("pauseReasons", new JSONArray(reasons))
                    .put(
                            "sourcePackage",
                            FrameGeneration.source.isEmpty()
                                    ? JSONObject.NULL
                                    : FrameGeneration.source)
                    .put(
                            "inputSize",
                            inputWidth > 0
                                    ? new JSONObject()
                                            .put("width", inputWidth)
                                            .put("height", inputHeight)
                                    : JSONObject.NULL)
                    .put(
                            "outputSize",
                            outputWidth > 0
                                    ? new JSONObject()
                                            .put("width", outputWidth)
                                            .put("height", outputHeight)
                                    : JSONObject.NULL)
                    .put(
                            "processingMs",
                            FrameGeneration.running
                                            && !FrameGeneration.paused
                                            && FrameGeneration.processingMs >= 0
                                    ? FrameGeneration.processingMs
                                    : JSONObject.NULL)
                    .put(
                            "processingBasis",
                            FrameCompute.gpu() ? "JNI_wall_time" : "readback_to_texture_submit")
                    .put("status", FrameGeneration.status)
                    .put("lastError", error.isEmpty() ? JSONObject.NULL : error)
                    .put("consentState", consent)
                    .put("supportedBackends", new JSONArray(Arrays.asList("WFG", "LSFG")))
                    .put(
                            "supportedMultipliers",
                            FrameCompute.gpu()
                                    ? new JSONArray(Arrays.asList(2, 4))
                                    : new JSONArray().put(2))
                    .put("session", FrameGeneration.session)
                    .put("rateRevision", FrameGeneration.rateRevision)
                    .put(
                            "cleanupPending",
                            FrameGeneration.instance != null && FrameGeneration.instance.stopped);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static synchronized void configure(String backend, int multiplier) {
        configure(backend, multiplier, FrameCompute.mode);
    }

    static synchronized void changeCompute(String mode) {
        configure(
                FrameGeneration.backend == 0 ? "WFG" : "LSFG",
                mode.equals("GPU") ? FrameCompute.preferredMultiplier() : 2,
                mode);
    }

    public static synchronized void configure(String backend, int multiplier, String mode) {
        FrameCompute.validate(mode);
        if (!mode.equals("GPU") && multiplier != 2)
            throw new IllegalArgumentException("混合与 NPU 仅支持 ×2");
        if (!Arrays.asList("WFG", "LSFG").contains(backend) || (multiplier != 2 && multiplier != 4))
            throw new IllegalArgumentException("仅支持 WFG/LSFG 与 ×2/×4");
        boolean reroute = !mode.equals(FrameCompute.mode);
        FrameCompute.select(mode);
        FrameGeneration.processingMs = -1;
        FrameGeneration.backend = backend.equals("LSFG") ? 1 : 0;
        FrameGeneration.multiplier = multiplier;
        revision++;
        if (reroute) SharedCapture.resetInterpolation();
        FrameGeneration.invalidateRate();
        changed();
    }

    static synchronized int configuration() {
        return FrameGeneration.backend * 10 + FrameGeneration.multiplier;
    }

    public static void request(Context context, String pkg) {
        if (!studio.handheld.sidebar.plugins.PackageRuntime.get(context).engineEnabled("framegen"))
            throw new IllegalStateException("请先启用游戏补帧插件");
        if (FrameGeneration.instance != null || enabled)
            throw new IllegalStateException("已有会话，请先停止并等待清理");
        if (Build.VERSION.SDK_INT < 33) throw new IllegalStateException("此补帧通道需要 Android 13 或更新版本");
        if (pkg == null || pkg.isEmpty()) pkg = context.getPackageName();
        if (!pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
            throw new IllegalArgumentException("无效源应用");
        pause("console", CaptureForeground.console());
        if (SidebarService.instance == null || !SidebarService.instance.interactive())
            throw new IllegalStateException("需要解锁且侧栏服务在线");
        FrameCompute.active = "";
        FrameCompute.inferenceMs = -1;
        FrameGeneration.source = pkg;
        int epoch = ++FrameGeneration.requestEpoch;
        enabled = true;
        phase = "awaitingConsent";
        consent = "awaiting";
        error = "";
        inputWidth = inputHeight = outputWidth = outputHeight = 0;
        FrameGeneration.status = "等待系统采集授权";
        changed();
        try {
            long id = SharedCapture.activeId();
            if (id != 0) {
                approve(epoch);
                context.startForegroundService(
                        new Intent(context, FrameGeneration.class)
                                .putExtra("package", pkg)
                                .putExtra("epoch", epoch)
                                .putExtra("sharedCapture", id));
                return;
            }
            context.startActivity(
                    new Intent(context, CaptureConsentActivity.class)
                            .putExtra("package", pkg)
                            .putExtra("epoch", epoch)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            reject(epoch, e.getMessage());
            throw e;
        }
    }

    public static void reject(int epoch, String reason) {
        if (epoch != FrameGeneration.requestEpoch) return;
        enabled = false;
        phase = "idle";
        consent = "denied";
        FrameGeneration.status = reason;
        changed();
    }

    public static void approve(int epoch) {
        if (epoch != FrameGeneration.requestEpoch || !enabled) return;
        phase = "starting";
        consent = "granted";
        FrameGeneration.status = "启动中";
        changed();
    }

    public static synchronized void pause(String reason, boolean value) {
        if (value) reasons.add(reason);
        else reasons.remove(reason);
        boolean next = !reasons.isEmpty();
        if (next != FrameGeneration.paused) FrameGeneration.invalidateRate();
        FrameGeneration.paused = next;
        if (next) {
            FrameCompute.inferenceMs = -1;
            FrameCompute.active = "";
        }
        if (FrameGeneration.running) {
            phase = next ? "paused" : "running";
            FrameGeneration.status =
                    next ? (reasons.contains("console") ? "控制台待命 · 自行进入游戏生效" : "已暂停") : "运行中";
        }
        FrameGeneration f = FrameGeneration.instance;
        if (f != null) {
            if (next) {
                f.reset = true;
                f.outputReady = false;
            }
            f.main.post(f::updateVisibility);
        }
        UpscaleService us = UpscaleService.instance;
        if (us != null) us.main.post(us::visibility);
        changed();
    }

    static void running() {
        phase = FrameGeneration.paused ? "paused" : "running";
        FrameGeneration.status = FrameGeneration.paused ? "待命 · 自行进入游戏生效" : "运行中";
        changed();
    }

    static void failed(String reason) {
        enabled = false;
        phase = "failed";
        consent = "required";
        error = reason;
        FrameGeneration.processingMs = -1;
        FrameGeneration.invalidateRate();
        changed();
    }

    static synchronized void stopped() {
        enabled = false;
        if (!phase.equals("failed")) {
            phase = "idle";
            FrameGeneration.status = "已停止";
        }
        consent = "required";
        reasons.clear();
        FrameGeneration.paused = false;
        changed();
    }

    public static void stop(Context c) {
        phase = "idle";
        FrameGeneration.stop(c);
    }

    public static void fail(Context c, String reason) {
        failed(reason);
        FrameGeneration.status = reason;
        FrameGeneration.stop(c);
    }

    public static void foreground(Context c, String pkg, String cls) {
        if (!enabled || CaptureForeground.transientUi(pkg, cls)) return;
        if (!CaptureForeground.game(pkg)) {
            pause(pkg.equals(c.getPackageName()) ? "console" : "background", true);
            return;
        }
        boolean waiting;
        synchronized (FrameSession.class) {
            waiting = reasons.contains("console") || reasons.contains("background");
        }
        if (waiting) {
            FrameGeneration.source = pkg;
            FrameGeneration.invalidateRate();
            pause("console", false);
            pause("background", false);
        } else if (!pkg.equals(FrameGeneration.source)) {
            stop(c);
            FrameGeneration.status = "源应用已切换";
            changed();
        }
    }
}
