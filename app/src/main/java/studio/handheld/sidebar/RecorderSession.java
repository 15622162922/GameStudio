package studio.handheld.sidebar;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Point;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/** Public recorder state and configuration. All UI and package clients share this owner. */
public final class RecorderSession {
    public static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    public static volatile Runnable listener;
    public static volatile String state = "idle",
            status = "待机",
            error = "",
            resolution = "1080p",
            codec = "H.264",
            hotkey = "L3 + R3",
            source = "原始";
    public static volatile int fps = 60,
            bitrate = 16,
            systemVolume = 100,
            micGain = 60,
            epoch,
            effectiveFps = 60,
            width,
            height,
            maxFps;
    public static volatile boolean systemAudio = true,
            mic = false,
            floating = true,
            audioGranted,
            actualSystem,
            actualMic;
    public static volatile long startedAt, elapsedMs, videoFrames;
    public static volatile double systemPeak, micPeak;
    public static volatile String encoder = "", audioNote = "";
    public static volatile JSONArray files = new JSONArray();
    public static volatile JSONObject lastFile;
    private static Context context;
    private static boolean initialized;
    private static final Map<String, Plan> PLANS = new HashMap<>();
    private static final Set<Integer> pressed = new HashSet<>();
    private static boolean chord;
    private static int inputDevice = -1;

    public static final class Plan {
        public String name, mime;
        public int width, height, fps, maxFps, bitrate;
    }

    public static synchronized void init(Context c) {
        if (initialized) return;
        initialized = true;
        context = c.getApplicationContext();
        try {
            JSONObject p =
                    new JSONObject(
                            context.getSharedPreferences("recorder", 0).getString("config", "{}"));
            apply(p);
        } catch (Exception ignored) {
        }
        IO.execute(
                () -> {
                    String pending =
                            context.getSharedPreferences("recorder", 0).getString("pending", null);
                    if (pending != null) {
                        try {
                            Uri uri = Uri.parse(pending);
                            context.getContentResolver().delete(uri, null, null);
                        } catch (Exception e) {
                            android.util.Log.w("OdinRecorder", "Pending cleanup", e);
                        }
                        context.getSharedPreferences("recorder", 0)
                                .edit()
                                .remove("pending")
                                .apply();
                    }
                    refreshFiles();
                });
        refreshPlan();
    }

    public static boolean busy() {
        return !state.equals("idle") && !state.equals("error");
    }

    public static boolean recording() {
        return state.equals("recording");
    }

    public static void changed() {
        Runnable r = listener;
        if (r != null) MAIN.post(r);
    }

    private static JSONObject config() {
        try {
            return new JSONObject()
                    .put("source", source)
                    .put("resolution", resolution)
                    .put("fps", fps)
                    .put("bitrateMbps", bitrate)
                    .put("codec", codec)
                    .put("systemAudio", systemAudio)
                    .put("systemAudioVolume", systemVolume)
                    .put("mic", mic)
                    .put("micGain", micGain)
                    .put("floatingTimer", floating)
                    .put("hotkey", hotkey);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void apply(JSONObject p) throws Exception {
        String res = p.optString("resolution", resolution),
                enc = p.optString("codec", codec),
                key = p.optString("hotkey", hotkey);
        int f = p.optInt("fps", fps),
                b = p.optInt("bitrateMbps", bitrate),
                sv = p.optInt("systemAudioVolume", systemVolume),
                mg = p.optInt("micGain", micGain);
        if (!Arrays.asList("720p", "1080p", "原生").contains(res)
                || !Arrays.asList("H.264", "H.265").contains(enc)
                || !Arrays.asList("L3 + R3", "SELECT + R3", "关闭").contains(key)
                || !Arrays.asList(30, 60, 120).contains(f)
                || !Arrays.asList(8, 16, 24, 40).contains(b)
                || sv < 0
                || sv > 100
                || mg < 0
                || mg > 100) throw new IllegalArgumentException("无效录制参数");
        String requestedSource = p.optString("source", source);
        if (!Arrays.asList("原始", "强化后").contains(requestedSource))
            throw new IllegalArgumentException("无效画面来源");
        source = requestedSource;
        resolution = res;
        codec = enc;
        hotkey = key;
        fps = f;
        bitrate = b;
        systemVolume = sv;
        micGain = mg;
        systemAudio = p.optBoolean("systemAudio", systemAudio);
        mic = p.optBoolean("mic", mic);
        floating = p.optBoolean("floatingTimer", floating);
    }

    public static synchronized void configure(JSONObject p) throws Exception {
        if (busy())
            for (String k :
                    Arrays.asList(
                            "resolution", "fps", "bitrateMbps", "codec", "systemAudio", "mic"))
                if (p.has(k)) throw new IllegalStateException("录制期间仅可调整来源、音量、增益、浮标和热键");
        apply(p);
        context.getSharedPreferences("recorder", 0)
                .edit()
                .putString("config", config().toString())
                .apply();
        if (!busy()) refreshPlan();
        changed();
    }

    private static void refreshPlan() {
        try {
            Plan p = plan(context);
            maxFps = p.maxFps;
            width = p.width;
            height = p.height;
            effectiveFps = p.fps;
            encoder = p.name;
        } catch (Exception e) {
            maxFps = 0;
            encoder = "";
        }
    }

    public static synchronized Plan plan(Context c) throws Exception {
        Point screen = new Point();
        c.getSystemService(WindowManager.class).getDefaultDisplay().getRealSize(screen);
        int w =
                resolution.equals("720p")
                        ? 1280
                        : resolution.equals("1080p") ? 1920 : Math.max(screen.x, screen.y);
        int h =
                resolution.equals("720p")
                        ? 720
                        : resolution.equals("1080p") ? 1080 : Math.min(screen.x, screen.y);
        if (screen.x < screen.y) {
            int t = w;
            w = h;
            h = t;
        }
        if (resolution.equals("原生")) {
            w = (w + 15) / 16 * 16;
            h = (h + 15) / 16 * 16;
        }
        String mime = codec.equals("H.265") ? "video/hevc" : "video/avc",
                key = mime + ":" + w + ":" + h;
        Plan cached = PLANS.get(key), chosen = null;
        if (cached == null) {
            for (MediaCodecInfo info :
                    new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!info.isEncoder()
                        || !info.isHardwareAccelerated()
                        || !Arrays.asList(info.getSupportedTypes()).contains(mime)) continue;
                MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(mime);
                boolean surface = false;
                for (int color : caps.colorFormats)
                    if (color == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        surface = true;
                if (!surface) continue;
                MediaCodecInfo.VideoCapabilities v = caps.getVideoCapabilities();
                if (!v.isSizeSupported(w, h)) continue;
                int max = (int) Math.floor(v.getSupportedFrameRatesFor(w, h).getUpper());
                if (max < 30) continue;
                Plan p = new Plan();
                p.name = info.getName();
                p.mime = mime;
                p.width = w;
                p.height = h;
                p.maxFps = max;
                p.bitrate = v.getBitrateRange().getUpper();
                if (chosen == null || p.maxFps > chosen.maxFps) chosen = p;
            }
            if (chosen == null) throw new IllegalStateException("硬件编码器不支持当前尺寸");
            PLANS.put(key, chosen);
            cached = chosen;
        }
        Plan p = new Plan();
        p.name = cached.name;
        p.mime = cached.mime;
        p.width = w;
        p.height = h;
        p.maxFps = cached.maxFps;
        p.fps = Math.min(fps, cached.maxFps);
        p.bitrate = Math.min(bitrate * 1000000, cached.bitrate);
        return p;
    }

    public static synchronized JSONObject snapshot() {
        try {
            if (recording()) elapsedMs = SystemClock.elapsedRealtime() - startedAt;
            StatFs fs = new StatFs(Environment.getExternalStorageDirectory().getAbsolutePath());
            return config().put("state", state)
                    .put("recording", recording())
                    .put("elapsedSec", elapsedMs / 1000)
                    .put("requestedFps", fps)
                    .put("fps", effectiveFps)
                    .put("maxSupportedFps", maxFps)
                    .put("width", width)
                    .put("height", height)
                    .put("encoder", encoder)
                    .put("capture", SharedCapture.snapshot())
                    .put("supportedSources", new JSONArray(Arrays.asList("原始", "强化后")))
                    .put("actualSystemAudio", actualSystem)
                    .put("actualMic", actualMic)
                    .put(
                            "audioPermissionGranted",
                            context != null
                                    && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                                            == PackageManager.PERMISSION_GRANTED)
                    .put("systemAudioPeak", systemPeak)
                    .put("micPeak", micPeak)
                    .put("audioStatus", audioNote)
                    .put("capturedVideoFrames", videoFrames)
                    .put("saveDir", "Movies/Odin")
                    .put("freeStorageGb", fs.getAvailableBytes() / 1e9)
                    .put("freeStorageBytes", fs.getAvailableBytes())
                    .put(
                            "usedStorageRatio",
                            1.0 - (double) fs.getAvailableBytes() / fs.getTotalBytes())
                    .put("lastFile", lastFile == null ? JSONObject.NULL : lastFile)
                    .put("fileCount", files.length())
                    .put("files", files)
                    .put("statusText", status)
                    .put("lastError", error.isEmpty() ? JSONObject.NULL : error);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static void request(Context c, String caller) {
        init(c);
        if (busy() || RecorderService.instance != null)
            throw new IllegalStateException("录制会话正在使用或清理");
        if (SidebarService.instance == null || !SidebarService.instance.interactive())
            throw new IllegalStateException("请解锁并连接侧栏服务");
        if (new StatFs(Environment.getExternalStorageDirectory().getAbsolutePath())
                        .getAvailableBytes()
                < 128L * 1024 * 1024) throw new IllegalStateException("可用空间不足 128 MB");
        refreshPlan();
        if (maxFps == 0) throw new IllegalStateException("硬件编码器不支持当前配置");
        int next = ++epoch;
        state = "awaiting_consent";
        status = "等待录制授权";
        error = "";
        audioNote = "";
        elapsedMs = videoFrames = 0;
        systemPeak = micPeak = 0;
        actualSystem = actualMic = false;
        changed();
        try {
            long id = SharedCapture.activeId();
            boolean confirm = id != 0 && !"official.core".equals(caller);
            if (id != 0 && !systemAudio && !mic && !confirm) {
                c.startForegroundService(
                        new Intent(c, RecorderService.class)
                                .putExtra("epoch", next)
                                .putExtra("sharedCapture", id));
            } else
                c.startActivity(
                        new Intent(c, RecorderConsentActivity.class)
                                .putExtra("epoch", next)
                                .putExtra("sharedCapture", id)
                                .putExtra("confirmCaller", confirm ? caller : null)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            reject(e.getMessage());
        }
    }

    public static void reject(String why) {
        ++epoch;
        state = "idle";
        status = why;
        changed();
    }

    public static void stop(Context c) {
        ++epoch;
        RecorderService s = RecorderService.instance;
        if (s != null) {
            state = "stopping";
            status = "正在封装录像";
            s.requestStop("");
        } else {
            state = "idle";
            status = "已停止";
        }
        changed();
    }

    public static void fail(String why) {
        state = "error";
        status = why;
        error = why;
        changed();
    }

    public interface Result {
        void done(Object value, Exception error);
    }

    public static void filesOperation(String operation, JSONObject args, Result callback) {
        IO.execute(
                () -> {
                    try {
                        Object result;
                        if (operation.equals("listFiles")) {
                            refreshFiles();
                            result = files;
                        } else {
                            String requested = args.getString("uri");
                            refreshFiles();
                            JSONObject found = null;
                            for (int n = 0; n < files.length(); n++) {
                                JSONObject f = files.getJSONObject(n);
                                if (f.getString("uri").equals(requested)) found = f;
                            }
                            if (found == null) throw new IllegalArgumentException("录像不在本应用录像库中");
                            Uri uri = Uri.parse(requested);
                            if (operation.equals("deleteFile")) {
                                if (context.getContentResolver().delete(uri, null, null) != 1)
                                    throw new IllegalStateException("删除失败");
                                if (lastFile != null && lastFile.optString("uri").equals(requested))
                                    lastFile = null;
                                refreshFiles();
                                result = new JSONObject().put("deleted", true);
                            } else if (operation.equals("openFile")) {
                                context.startActivity(
                                        new Intent(Intent.ACTION_VIEW)
                                                .setDataAndType(uri, "video/mp4")
                                                .addFlags(
                                                        Intent.FLAG_ACTIVITY_NEW_TASK
                                                                | Intent
                                                                        .FLAG_GRANT_READ_URI_PERMISSION));
                                result = new JSONObject().put("opened", true);
                            } else throw new IllegalArgumentException("无效录像操作");
                        }
                        MAIN.post(() -> callback.done(result, null));
                    } catch (Exception e) {
                        MAIN.post(() -> callback.done(null, e));
                    }
                });
    }

    public static void refreshFiles() {
        try {
            String[] cols = {
                "_id", "_display_name", "_size", "duration", "width", "height", "mime_type"
            };
            JSONArray result = new JSONArray();
            try (Cursor cursor =
                    context.getContentResolver()
                            .query(
                                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                                    cols,
                                    "relative_path = ? AND is_pending = 0 AND owner_package_name ="
                                        + " ?",
                                    new String[] {"Movies/Odin/", context.getPackageName()},
                                    "date_added DESC")) {
                while (cursor != null && cursor.moveToNext()) {
                    JSONObject f =
                            new JSONObject()
                                    .put(
                                            "uri",
                                            ContentUris.withAppendedId(
                                                            MediaStore.Video.Media
                                                                    .EXTERNAL_CONTENT_URI,
                                                            cursor.getLong(0))
                                                    .toString())
                                    .put("name", cursor.getString(1))
                                    .put("sizeBytes", cursor.getLong(2))
                                    .put("durationMs", cursor.getLong(3))
                                    .put("width", cursor.getInt(4))
                                    .put("height", cursor.getInt(5))
                                    .put("mime", cursor.getString(6));
                    result.put(f);
                }
            }
            files = result;
            changed();
        } catch (Exception e) {
            android.util.Log.w("OdinRecorder", "Library query", e);
        }
    }

    public static boolean key(KeyEvent e) {
        if (hotkey.equals("关闭")) return false;
        int
                a =
                        hotkey.equals("L3 + R3")
                                ? KeyEvent.KEYCODE_BUTTON_THUMBL
                                : KeyEvent.KEYCODE_BUTTON_SELECT,
                b = KeyEvent.KEYCODE_BUTTON_THUMBR,
                k = e.getKeyCode();
        if (k != a && k != b) return false;
        if (inputDevice != e.getDeviceId()) {
            resetKeys();
            inputDevice = e.getDeviceId();
        }
        boolean consumed = chord;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            pressed.add(k);
            if (!chord && e.getRepeatCount() == 0 && pressed.contains(a) && pressed.contains(b)) {
                chord = true;
                consumed = true;
                studio.handheld.sidebar.plugins.PackageRuntime.get(context)
                        .getCore()
                        .recorderHotkey();
            }
        } else {
            pressed.remove(k);
            if (pressed.isEmpty()) chord = false;
        }
        return consumed;
    }

    public static void resetKeys() {
        pressed.clear();
        chord = false;
        inputDevice = -1;
    }
}
