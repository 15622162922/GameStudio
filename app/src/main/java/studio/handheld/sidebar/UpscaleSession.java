package studio.handheld.sidebar;

import android.content.*;
import android.os.*;
import org.json.*;
import java.util.*;

/** Shared asynchronous spatial-upscale state; no UI owns the capture session. */
public final class UpscaleSession {
    public static volatile Runnable listener;
    public static volatile boolean enabled, paused, cleaning, lowResolution;
    public static volatile String inputMode = "auto";
    public static volatile int manualHeight = 720;
    public static volatile boolean sourceVerified;
    public static volatile String algorithm = "SGSR",
            quality = "均衡",
            phase = "idle",
            source = "",
            mode = "sameResRcas",
            status = "未启用",
            error = "",
            consent = "required";
    public static volatile int sharpen = 35,
            epoch,
            inputWidth,
            inputHeight,
            outputWidth,
            outputHeight;
    public static volatile double gpuMs = -1, outputFps = -1, actualRatio = 1, lastGpuMs = -1;
    public static volatile long lastGpuSampleElapsedMs;
    private static final Set<String> reasons = new LinkedHashSet<>();
    private static final Handler main = new Handler(Looper.getMainLooper());

    public static double ratio() {
        return quality.equals("性能") ? .5 : quality.equals("画质") ? .9 : .7;
    }

    public static void changed() {
        Runnable r = listener;
        if (r != null) main.post(r);
    }

    public static synchronized JSONObject snapshot() {
        try {
            return new JSONObject()
                    .put("capture", SharedCapture.snapshot())
                    .put("enabled", enabled)
                    .put("algorithm", algorithm)
                    .put("quality", quality)
                    .put("inputMode", inputMode)
                    .put("manualHeight", manualHeight)
                    .put(
                            "supportedInputModes",
                            new JSONArray(Arrays.asList("auto", "manual", "system")))
                    .put("supportedManualHeights", new JSONArray(Arrays.asList(540, 720, 900)))
                    .put("sourceVerified", sourceVerified)
                    .put("lowResolution", lowResolution)
                    .put("downscaleRatio", lowResolution ? ratio() : 1)
                    .put("lowResolutionNotice", "可选低分渲染 · 手动重开游戏生效")
                    .put("actualSourceRatio", actualRatio)
                    .put("sharpen", sharpen)
                    .put("state", phase)
                    .put("pauseReasons", new JSONArray(reasons))
                    .put("sourcePackage", source.isEmpty() ? JSONObject.NULL : source)
                    .put("inputSize", size(inputWidth, inputHeight))
                    .put("outputSize", size(outputWidth, outputHeight))
                    .put("effectiveMode", mode)
                    .put("gpuMs", enabled && !paused && gpuMs >= 0 ? gpuMs : JSONObject.NULL)
                    .put("lastGpuMs", lastGpuMs >= 0 ? lastGpuMs : JSONObject.NULL)
                    .put(
                            "lastGpuSampleElapsedMs",
                            lastGpuSampleElapsedMs > 0 ? lastGpuSampleElapsedMs : JSONObject.NULL)
                    .put("gpuTimingBasis", "GL_EXT_disjoint_timer_query")
                    .put(
                            "outputFps",
                            enabled && !paused && outputFps >= 0 ? outputFps : JSONObject.NULL)
                    .put("outputFpsBasis", "GPU_passes_per_second")
                    .put("lastError", error.isEmpty() ? JSONObject.NULL : error)
                    .put("status", status)
                    .put("consentState", consent)
                    .put("supportedAlgorithms", new JSONArray(Arrays.asList("SGSR", "FSR")))
                    .put("supportedQualities", new JSONArray(Arrays.asList("性能", "均衡", "画质")))
                    .put(
                            "cleanupPending",
                            cleaning
                                    || UpscaleService.instance != null
                                            && UpscaleService.instance.stopped);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object size(int w, int h) throws Exception {
        return w > 0 ? new JSONObject().put("width", w).put("height", h) : JSONObject.NULL;
    }

    public static synchronized void configure(JSONObject args) {
        String a = args.optString("algorithm", algorithm), q = args.optString("quality", quality);
        int sharp = args.optInt("sharpen", sharpen);
        String mode =
                args.optString(
                        "inputMode",
                        args.has("lowResolution")
                                ? (args.optBoolean("lowResolution") ? "system" : "auto")
                                : inputMode);
        int height = args.optInt("manualHeight", manualHeight);
        if (!Arrays.asList("SGSR", "FSR").contains(a)
                || !Arrays.asList("性能", "均衡", "画质").contains(q)
                || sharp < 0
                || sharp > 100
                || !Arrays.asList("auto", "manual", "system").contains(mode)
                || !Arrays.asList(540, 720, 900).contains(height))
            throw new IllegalArgumentException("无效超分配置");
        boolean resize =
                !inputMode.equals(mode)
                        || ("manual".equals(mode) && height != manualHeight)
                        || ("system".equals(mode) && !quality.equals(q));
        algorithm = a;
        quality = q;
        sharpen = sharp;
        inputMode = mode;
        manualHeight = height;
        lowResolution = "system".equals(mode);
        UpscaleService service = UpscaleService.instance;
        if (enabled && resize && service != null) service.reconfigure();
        changed();
    }

    public static void request(Context c, String pkg, Boolean restart) {
        if (!studio.handheld.sidebar.plugins.PackageRuntime.get(c).engineEnabled("upscale"))
            throw new IllegalStateException("请先启用画面强化插件");
        if (enabled || cleaning || UpscaleService.instance != null)
            throw new IllegalStateException("超分会话仍在使用或清理中");
        if (pkg == null || pkg.isEmpty()) pkg = c.getPackageName();
        if (!pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
            throw new IllegalArgumentException("无效源应用");
        pause("console", CaptureForeground.console());
        if (SidebarService.instance == null || !SidebarService.instance.interactive())
            throw new IllegalStateException("请解锁并连接侧栏服务");
        source = pkg;
        enabled = true;
        phase = "awaitingConsent";
        consent = "awaiting";
        error = "";
        sourceVerified = false;
        actualRatio = 1;
        mode = "sameResRcas";
        status = "等待系统采集授权";
        inputWidth = inputHeight = outputWidth = outputHeight = 0;
        gpuMs = outputFps = lastGpuMs = -1;
        lastGpuSampleElapsedMs = 0;
        int next = ++epoch;
        changed();
        Intent i =
                new Intent(c, UpscaleConsentActivity.class)
                        .putExtra("epoch", next)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (restart != null) i.putExtra("restart", restart);
        try {
            long id = SharedCapture.activeId();
            if (id != 0) {
                consent = "granted";
                phase = "starting";
                status = "接入共享采集";
                changed();
                c.startForegroundService(
                        new Intent(c, UpscaleService.class)
                                .putExtra("epoch", next)
                                .putExtra("sharedCapture", id));
            } else c.startActivity(i);
        } catch (Exception e) {
            fail(c, e.toString());
        }
    }

    public static synchronized void pause(String reason, boolean on) {
        if (on) reasons.add(reason);
        else reasons.remove(reason);
        paused = !reasons.isEmpty();
        if (phase.equals("running") || phase.equals("paused"))
            phase = paused ? "paused" : "running";
        UpscaleService s = UpscaleService.instance;
        if (s != null) s.main.post(s::visibility);
        changed();
    }

    public static void stop(Context c) {
        boolean hadSession = enabled;
        ++epoch;
        enabled = false;
        phase = "idle";
        status = "已停止";
        consent = "required";
        gpuMs = outputFps = -1;
        synchronized (UpscaleSession.class) {
            reasons.clear();
            paused = false;
        }
        UpscaleService s = UpscaleService.instance;
        if (s != null) {
            cleaning = true;
            s.stopped = true;
            s.stopSelf();
        } else {
            c.stopService(new Intent(c, UpscaleService.class));
            if (hadSession) {
                cleaning = true;
                DeviceTasks.run(
                        c,
                        DeviceTasks.command("upscale-stop"),
                        r -> {
                            cleaning = false;
                            changed();
                        });
            }
        }
        changed();
    }

    public static void fail(Context c, String why) {
        stop(c);
        phase = "failed";
        status = why;
        error = why;
        changed();
    }

    public static void foreground(Context c, String pkg, String cls) {
        if (!enabled || CaptureForeground.transientUi(pkg, cls)) return;
        if (!CaptureForeground.game(pkg)) {
            pause(pkg.equals(c.getPackageName()) ? "console" : "background", true);
            return;
        }
        boolean waiting;
        synchronized (UpscaleSession.class) {
            waiting = reasons.contains("console") || reasons.contains("background");
        }
        if (waiting) {
            source = pkg;
            UpscaleService s = UpscaleService.instance;
            if (s != null) s.reconfigure();
            pause("console", false);
            pause("background", false);
        } else if (!pkg.equals(source)) {
            stop(c);
            status = "源应用已切换";
            changed();
        }
    }
}
