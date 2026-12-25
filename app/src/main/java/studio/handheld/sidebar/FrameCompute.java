package studio.handheld.sidebar;

import android.content.Context;
import android.app.KeyguardManager;
import studio.handheld.sidebar.plugins.EnginePacks;
import android.os.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.Executors;

/** The switch opts this app into inference. It does not install or unload drivers. */
public final class FrameCompute {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.ExecutorService PROBE =
            Executors.newSingleThreadExecutor();
    private static volatile InterpolationAdapter adapter;
    private static Context appContext;
    private static android.content.SharedPreferences prefs;
    private static boolean probing;
    private static volatile boolean ready;
    private static String detail = "";
    private static String probeError = "";
    private static NpuProbeIssue issue;
    public static volatile String mode = "GPU";
    public static volatile double inferenceMs = -1;
    public static volatile String active = "";

    private static final java.util.concurrent.atomic.AtomicInteger inFlight =
            new java.util.concurrent.atomic.AtomicInteger();

    public static boolean isBusy() {
        return inFlight.get() > 0;
    }

    private static volatile int generation;
    private static boolean attached, desired, verified, blocked, owned, attemptMade;
    private static NpuPlatform platform = NpuPlatform.UNSUPPORTED;
    private static NpuPlatform.State presence = NpuPlatform.State.UNSUPPORTED;
    private static int boot = -1;
    private static String stamp = "";

    private static boolean autoRestore() {
        return attached
                && prefs != null
                && prefs.getBoolean("restoreOnBoot", false)
                && stamp.equals(prefs.getString("stamp", ""));
    }

    private static void forgetRequests() {
        if (prefs != null)
            prefs.edit()
                    .remove("restoreOnBoot")
                    .remove("requestedBoot")
                    .remove("restoreWhenReady")
                    .remove("pluginAllow")
                    .remove("stamp")
                    .remove("probeGuard")
                    .remove("event")
                    .remove("jobAttempts")
                    .remove("jobResult")
                    .remove("eventBoot")
                    .remove("eventState")
                    .remove("eventTime")
                    .apply();
    }

    private static String requestedCompute = "GPU";

    public static void prefer(String mode) {
        requestedCompute = mode;
    }

    public static boolean available() {
        return ready;
    }

    private static boolean motionPass, midpointPass;
    private static long verifiedAt;

    private static void clearProbe() {
        generation++;
        probing = ready = verified = motionPass = midpointPass = false;
        verifiedAt = 0;
        detail = "";
        probeError = "";
        issue = null;
    }

    private static void release() {
        clearProbe();
        if (!gpu()) FrameSession.changeCompute("GPU");
    }

    private static void switchOff() {
        desired = blocked = attemptMade = false;
        forgetRequests();
        release();
        if (owned && platform.canRelease()) platform.releaseActivation();
        owned = false;
        presence = platform.read();
    }

    public static void attach(Context context, boolean enabled) {
        if (attached == enabled) return;
        attached = enabled;
        if (!enabled) {
            appContext = null;
            switchOff();
            platform = NpuPlatform.UNSUPPORTED;
            adapter = null;
            presence = NpuPlatform.State.UNSUPPORTED;
            FrameSession.changed();
            return;
        }
        appContext = context.getApplicationContext();
        OdinCdspActivator.attach(context);
        prefs = context.getSharedPreferences(NpuRestoreReceiver.PREFS, 0);
        boot = NpuRestoreReceiver.boot(context);
        stamp = NpuRestoreReceiver.stamp(EnginePacks.get(context));
        adapter = DeviceAdapter.create(context).interpolation();
        platform = adapter.platform();
        presence = platform.read();
        if (!stamp.equals(prefs.getString("stamp", ""))) forgetRequests();
        boolean sameBoot = NpuRestorePolicy.sameBoot(prefs.getInt("requestedBoot", -1), boot);
        desired =
                adapter.policy() == InterpolationAdapter.Policy.AUTOMATIC
                        || (adapter.policy() == InterpolationAdapter.Policy.SWITCH
                                && (autoRestore() || sameBoot));
        blocked = prefs.getBoolean("probeGuard", false);
        if (blocked) detail = "上次验证未完成 · 请手动复检";
    }

    private static boolean interactive(Context c) {
        return c.getSystemService(PowerManager.class).isInteractive()
                && !c.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private static void observe() {
        NpuPlatform.State now = platform.read();
        if (presence == now) return;
        NpuPlatform.State previous = presence;
        presence = now;
        if (now == NpuPlatform.State.MISSING) {
            // A disappearing driver invalidates even a still-running success callback.
            if (ready || probing) {
                blocked = true;
                prefs.edit().putBoolean("probeGuard", true).apply();
            }
            release();
            owned = false;
            issue = NpuProbeIssue.NO_DEVICE;
        } else if (previous == NpuPlatform.State.MISSING) {
            clearProbe();
        }
        FrameSession.changed();
    }

    private static void activate(boolean automatic) {
        if (attemptMade
                || platform.isActivating()
                || !NpuRestorePolicy.canActivate(platform, automatic, presence)) return;
        attemptMade = true;
        owned = platform.requestActivation();
        if (owned || platform.isActivating()) FrameSession.changed();
        observe();
    }

    private static NpuRestorePolicy.Step step(boolean interactive, boolean allowed) {
        boolean activating = platform.isActivating();
        return NpuRestorePolicy.next(
                desired,
                presence,
                ready,
                probing || activating,
                blocked,
                interactive,
                allowed,
                activating);
    }

    static NpuRestorePolicy.Step recover(Context context) {
        attach(context, true);
        if (!autoRestore()) return NpuRestorePolicy.Step.OFF;
        refresh(context, false);
        return step(interactive(context), true);
    }

    static void onActivationFinished(boolean activated) {
        MAIN.post(
                () -> {
                    if (!attached) return;
                    observe();
                    FrameSession.changed();
                    Context context = appContext;
                    if (!activated
                            || context == null
                            || !desired
                            || blocked
                            || probing
                            || ready
                            || isBusy()
                            || platform.isActivating()) return;
                    refresh(context, false);
                });
    }

    public static void refresh(Context context, boolean entering) {
        if (!attached || adapter == null || adapter.policy() == InterpolationAdapter.Policy.NONE)
            return;
        observe();
        if (!desired || blocked || probing || ready || isBusy() || platform.isActivating())
            return;
        boolean automatic = adapter.policy() == InterpolationAdapter.Policy.AUTOMATIC;
        if (!interactive(context)) return;
        if (autoRestore()) activate(true);
        if (step(true, entering || !automatic) == NpuRestorePolicy.Step.CHECK) begin(context);
    }

    public static void restoreWhenReady(boolean enabled) {
        if (!attached || adapter.policy() != InterpolationAdapter.Policy.SWITCH)
            throw new IllegalStateException("本机不需要手动管理 NPU");
        if (enabled && !desired) throw new IllegalStateException("请先允许使用 NPU");
        prefs.edit()
                .putBoolean("restoreOnBoot", enabled)
                .putString("stamp", stamp)
                .putInt("requestedBoot", desired ? boot : -1)
                .apply();
        FrameSession.changed();
    }

    public static void set(Context c, boolean enable) {
        if (!attached || adapter.policy() == InterpolationAdapter.Policy.NONE)
            throw new IllegalStateException("此设备暂无 NPU 适配");
        if (!enable && adapter.policy() != InterpolationAdapter.Policy.SWITCH)
            throw new IllegalStateException("此设备自动管理 NPU");
        if (!enable) {
            switchOff();
            FrameSession.changed();
            return;
        }
        if (!interactive(c)) throw new IllegalStateException("请先解锁掌机");
        desired = true;
        if (adapter.policy() == InterpolationAdapter.Policy.SWITCH)
            prefs.edit().putString("stamp", stamp).putInt("requestedBoot", boot).apply();
        observe();
        if (ready || probing) return;
        activate(false);
        if (platform.isActivating()) return;
        probe(c);
    }

    public static void probe(Context c) {
        if (!attached || adapter.policy() == InterpolationAdapter.Policy.NONE)
            throw new IllegalStateException("此设备暂无 NPU 适配");
        observe();
        if (platform.isActivating()) return;
        if (probing || ready) return;
        if (isBusy()) throw new IllegalStateException("上次验证仍在释放");
        if (!interactive(c)) throw new IllegalStateException("请先解锁掌机");
        if (presence == NpuPlatform.State.MISSING) {
            issue = NpuProbeIssue.NO_DEVICE;
            FrameSession.changed();
            return;
        }
        blocked = false;
        begin(c);
    }

    private static void begin(Context c) {
        clearProbe();
        probing = true;
        FrameSession.changed();
        Context app = c.getApplicationContext();
        int ticket = generation;
        InterpolationAdapter selected = adapter;
        inFlight.incrementAndGet();
        MAIN.postDelayed(
                () -> {
                    if (ticket != generation || !probing) return;
                    generation++;
                    probing = false;
                    blocked = true;
                    issue = NpuProbeIssue.TIMEOUT;
                    detail = issue.label;
                    probeError = "timeout";
                    verifiedAt = System.currentTimeMillis();
                    FrameSession.changed();
                },
                30000);
        PROBE.execute(
                () -> {
                    boolean success = false, first = false;
                    String reason = "";
                    NpuProbeIssue problem = null;
                    try {
                        // A native crash must never result in a boot-time retry loop.
                        if (!prefs.edit().putBoolean("probeGuard", true).commit())
                            throw new IllegalStateException("无法写入验证状态");
                        for (boolean hybrid : new boolean[] {true, false}) {
                            if (ticket != generation) break;
                            try (InterpolationAdapter.Engine engine = selected.open(app, hybrid)) {
                                verify(engine, hybrid);
                                if (hybrid) first = true;
                            }
                        }
                        success = true;
                    } catch (Throwable e) {
                        android.util.Log.w("OdinHTP", "Self-test failed", e);
                        Throwable t = e;
                        for (int i = 0; i < 8 && t.getCause() != null; i++) t = t.getCause();
                        reason = t.toString();
                        problem = NpuProbeIssue.classify(t, selected.missingCdspNode());
                    }
                    final String failure = reason;
                    final NpuProbeIssue result = problem;
                    boolean ok = success, motion = first;
                    MAIN.post(
                            () -> {
                                inFlight.decrementAndGet();
                                if (ticket != generation) return;
                                observe();
                                if (ticket != generation) return;
                                probing = false;
                                blocked = !ok;
                                prefs.edit().putBoolean("probeGuard", blocked).apply();
                                verified = ok;
                                ready = desired && ok;
                                motionPass = motion;
                                midpointPass = ok;
                                verifiedAt = System.currentTimeMillis();
                                probeError = failure;
                                issue = result;
                                detail = ok ? "" : result.label;
                                if (ready) {
                                    String saved = requestedCompute;
                                    if (!FrameSession.enabled
                                            && ("HYBRID".equals(saved) || "NPU".equals(saved)))
                                        FrameSession.changeCompute(saved);
                                }
                                FrameSession.changed();
                            });
                });
    }

    private static void verify(InterpolationAdapter.Engine e, boolean hybrid) throws Exception {
        // A deterministic translated texture checks motion direction and RGB synthesis,
        // even when the driver happens to return success on a corrupt graph.
        byte[] src = new byte[e.image(0).capacity()];
        new Random(10).nextBytes(src);
        for (int i = 3; i < src.length; i += 4) src[i] = -1;
        e.image(0).put(src).rewind();
        e.image(1).put(src, src.length - 16, 16).put(src, 0, src.length - 16).rewind();
        e.run(1);
        int bad = 0, n = 0;
        boolean phases = false;
        for (int y = 10; y < HtpInterpolator.H - 10; y += 13)
            for (int x = 10; x < HtpInterpolator.W - 10; x += 13) {
                int i = y * HtpInterpolator.W + x;
                if (hybrid
                        ? (e.result().get(i * 4) & 255) < 230
                        : Math.abs((e.result().get(i * 8) & 255) - (src[i * 4 - 8] & 255)) > 10)
                    bad++;
                if (!hybrid) {
                    for (int phase = 4; phase < 8; phase++)
                        if (Math.abs((e.result().get(i * 8 + phase) & 255) - 128) > 3)
                            phases = true;
                }
                n++;
            }
        if (bad * 20 > n || (!hybrid && !phases)) throw new NpuProbeIssue.NumericalMismatch();
    }

    private static int gpuMultiplier = 2;

    public static void rememberMultiplier(int value) {
        gpuMultiplier = value;
    }

    public static int preferredMultiplier() {
        return gpu() ? FrameGeneration.multiplier : gpuMultiplier;
    }

    static boolean gpu() {
        return "GPU".equals(mode);
    }

    static void validate(String next) {
        if ("GPU".equals(next)) return;
        if (!"HYBRID".equals(next) && !"NPU".equals(next))
            throw new IllegalArgumentException("未知补帧处理器");
        if (!ready) throw new IllegalStateException("请先通过 NPU 自检");
    }

    static void select(String next) {
        validate(next);
        if (gpu() && !"GPU".equals(next)) gpuMultiplier = FrameGeneration.multiplier;
        mode = next;
        // Requested compute belongs to a profile. The active selection may be a fallback.
        inferenceMs = -1;
        active = "";
    }

    static InterpolationAdapter.Engine open(Context c, boolean hybrid) throws Exception {
        if (!ready) throw new IllegalStateException("NPU 未就绪");
        return adapter.open(c, hybrid);
    }

    static void unavailable(int revision) {
        MAIN.post(
                () -> {
                    if (revision != FrameSession.revision || gpu()) return;
                    detail = "NPU 运行错误 · 请重新自检";
                    ready = false;
                    verified = false;
                    issue = NpuProbeIssue.INFERENCE;
                    blocked = true;
                    prefs.edit().putBoolean("probeGuard", true).apply();
                    FrameSession.changeCompute("GPU");
                    FrameGeneration.status = detail;
                    FrameSession.changed();
                });
    }

    static JSONArray supported() {
        JSONArray a = new JSONArray().put("GPU");
        if (ready) a.put("HYBRID").put("NPU");
        return a;
    }

    public static JSONObject snapshot() {
        try {
            InterpolationAdapter.Policy p =
                    adapter == null ? InterpolationAdapter.Policy.NONE : adapter.policy();
            boolean missing = presence == NpuPlatform.State.MISSING;
            boolean manual = p == InterpolationAdapter.Policy.SWITCH;
            boolean activating = platform.isActivating();
            String activationError = platform.activationError();
            String msg =
                    p == InterpolationAdapter.Policy.NONE
                            ? "此设备暂无 NPU 适配"
                            : activating
                                    ? "正在启用 NPU · 请稍候"
                                    : probing
                                            ? "正在验证运动估计与合成"
                                            : missing
                                                    ? (desired
                                                            ? (activationError.isEmpty()
                                                                    ? "等待系统驱动 · 当前使用 GPU"
                                                                    : "NPU 启用失败：" + activationError)
                                                            : "未检测到 cDSP 驱动 · GPU 可用")
                                            : ready
                                                    ? "双模型验证通过"
                                                    : !detail.isEmpty()
                                                            ? detail
                                                            : verified
                                                                    ? "双模型通过 · 尚未启用"
                                                                    : desired
                                                                            ? "等待验证 · 当前使用 GPU"
                                                                            : presence
                                                                                            == NpuPlatform
                                                                                                    .State
                                                                                                    .PRESENT
                                                                                    ? "已检测到驱动 ·"
                                                                                          + " 等待验证"
                                                                                    : "待检测系统驱动";
            JSONObject driver =
                    new JSONObject()
                            .put(
                                    "policy",
                                    manual
                                            ? "manual"
                                            : p == InterpolationAdapter.Policy.AUTOMATIC
                                                    ? "automatic"
                                                    : "unsupported")
                            .put("owner", owned ? "host" : "external")
                            .put("provider", platform.provider())
                            .put("canRestoreOnBoot", platform.canRestoreOnBoot())
                            .put("canActivate", platform.canActivate())
                            .put("canRelease", platform.canRelease())
                            .put("presence", presence.name().toLowerCase(Locale.ROOT))
                            .put(
                                    "state",
                                    p == InterpolationAdapter.Policy.NONE
                                            ? "unsupported"
                                            : activating
                                                    ? "activating"
                                                    : missing
                                                            ? "missing"
                                                            : verified ? "ready" : "unknown")
                            .put("activating", activating)
                            .put(
                                    "activationError",
                                    activationError.isEmpty() ? JSONObject.NULL : activationError);
            JSONObject recovery =
                    new JSONObject()
                            .put("blocked", blocked)
                            .put("state", step(true, true).name())
                            .put("appAutoRestore", autoRestore());
            if (attached && prefs != null && prefs.contains("event")) {
                recovery.put("jobResult", prefs.getString("jobResult", ""))
                        .put("jobAttempts", prefs.getInt("jobAttempts", 0))
                        .put("lastEvent", prefs.getString("event", ""))
                        .put("lastDriver", prefs.getString("eventState", ""))
                        .put("lastCheck", prefs.getLong("eventTime", 0))
                        .put(
                                "thisBoot",
                                NpuRestorePolicy.sameBoot(prefs.getInt("eventBoot", -1), boot));
            }
            JSONObject test =
                    new JSONObject()
                            .put(
                                    "state",
                                    activating
                                            ? "activating"
                                            : probing
                                                    ? "checking"
                                                    : verified
                                                            ? "passed"
                                                            : missing
                                                                    ? "blocked"
                                                                    : issue != null ? "failed" : "idle")
                            .put("verifiedAt", verifiedAt == 0 ? JSONObject.NULL : verifiedAt)
                            .put("motion", motionPass)
                            .put("midpoint", midpointPass);
            return new JSONObject()
                    .put("policy", p.name())
                    .put("enabled", ready)
                    .put("probing", probing)
                    .put("driver", driver)
                    .put("probe", test)
                    .put("recovery", recovery)
                    .put(
                            "desired",
                            new JSONObject()
                                    .put("enabled", desired)
                                    .put("restoreOnBoot", autoRestore())
                                    .put("restoreWhenReady", autoRestore()))
                    .put(
                            "activeCompute",
                            FrameGeneration.running && !FrameGeneration.paused && !active.isEmpty()
                                    ? active
                                    : JSONObject.NULL)
                    .put(
                            "probeIssue",
                            missing && !activating
                                    ? NpuProbeIssue.NO_DEVICE.code
                                    : issue == null ? JSONObject.NULL : issue.code)
                    .put("probeError", probeError.isEmpty() ? JSONObject.NULL : probeError)
                    .put("adapter", adapter == null ? "" : adapter.name())
                    .put("status", msg)
                    .put("supportedCompute", supported());
        } catch (JSONException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
