package studio.handheld.sidebar;

import android.content.Context;
import android.media.AudioManager;
import android.os.*;
import android.view.*;

/** Only adapters may call device-specific services. Unsupported is distinct from applied. */
public interface DeviceAdapter {
    default InterpolationAdapter interpolation() {
        return InterpolationAdapter.qnn(false);
    }

    enum Feature {
        BRIGHTNESS,
        VOLUME,
        VIBRATION,
        FPS,
        CPU_LIMIT,
        GPU_LIMIT,
        POWER_TARGET,
        FAN,
        FRAME_GENERATION
    }

    final class Result {
        public final boolean applied;
        public final String message;

        public Result(boolean a, String m) {
            applied = a;
            message = m;
        }
    }

    /** Values use the unit specified by each capability; CPU target identifies a cluster. */
    final class Request {
        public final Feature feature;
        public final String appPackage, target;
        public final int value;

        public Request(Feature f, String app, String target, int value) {
            this.feature = f;
            this.appPackage = app;
            this.target = target;
            this.value = value;
        }
    }

    default Result apply(Request request) {
        if (request == null) return new Result(false, "请求为空");
        if (!supports(request.feature)) return new Result(false, "此设备适配器尚不支持该能力");
        return apply(request.feature, request.value);
    }

    void execute(
            org.json.JSONObject command, java.util.function.Consumer<org.json.JSONObject> callback);

    default String[] fpsOptions() {
        return new String[] {"不限制"};
    }

    String name();

    boolean supports(Feature feature);

    int volume();

    int maxVolume();

    int brightness();

    Result apply(Feature feature, int value);

    boolean isMenuKey(KeyEvent event);

    static DeviceAdapter create(Context context) {
        return Build.MODEL.toLowerCase(java.util.Locale.ROOT).contains("odin")
                ? new OdinAdapter(context)
                : new AndroidAdapter(context);
    }
}

class AndroidAdapter implements DeviceAdapter {
    protected final Context context;
    private final AudioManager audio;

    AndroidAdapter(Context c) {
        context = c;
        audio = c.getSystemService(AudioManager.class);
    }

    public void execute(
            org.json.JSONObject command,
            java.util.function.Consumer<org.json.JSONObject> callback) {
        String op = command.optString("op");
        if ((op.equals("fan") || op.startsWith("fg-")) && !(this instanceof OdinAdapter)) {
            org.json.JSONObject error = DeviceTasks.command("error");
            try {
                error.put("ok", false).put("error", "该设备尚无风扇/补帧适配");
            } catch (Exception ignored) {
            }
            callback.accept(error);
            return;
        }
        DeviceTasks.run(context, command, callback);
    }

    public String name() {
        return "Android 通用";
    }

    public boolean supports(Feature f) {
        return (f == Feature.BRIGHTNESS && android.provider.Settings.System.canWrite(context))
                || f == Feature.VOLUME
                || (f == Feature.VIBRATION
                        && context.getSystemService(Vibrator.class).hasVibrator());
    }

    public int brightness() {
        return android.provider.Settings.System.getInt(
                context.getContentResolver(),
                android.provider.Settings.System.SCREEN_BRIGHTNESS,
                102);
    }

    public int volume() {
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC);
    }

    public int maxVolume() {
        return audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
    }

    public Result apply(Feature f, int value) {
        if (!supports(f)) return new Result(false, "此设备适配器尚不支持该能力");
        try {
            if (f == Feature.BRIGHTNESS) {
                if (value < 5 || value > 255) return new Result(false, "亮度超出范围");
                android.provider.Settings.System.putInt(
                        context.getContentResolver(),
                        android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                        0);
                if (!android.provider.Settings.System.putInt(
                                context.getContentResolver(),
                                android.provider.Settings.System.SCREEN_BRIGHTNESS,
                                value)
                        || brightness() != value) return new Result(false, "亮度回读不一致");
            } else if (f == Feature.VOLUME) {
                if (value < 0 || value > maxVolume()) return new Result(false, "音量超出范围");
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0);
            } else if (f == Feature.VIBRATION) {
                if (value < 0 || value > 255) return new Result(false, "震动强度超出范围");
                if (value == 0) context.getSystemService(Vibrator.class).cancel();
                else {
                    if (android.provider.Settings.System.getInt(
                                    context.getContentResolver(), "vibrate_on", 1)
                            == 0) return new Result(false, "系统震动已关闭，请使用手柄震动强度预览");
                    context.getSystemService(Vibrator.class)
                            .vibrate(VibrationEffect.createOneShot(55, value));
                    return new Result(false, "震动请求已发出，执行结果未确认");
                }
            }
            return new Result(true, "已应用");
        } catch (RuntimeException e) {
            return new Result(false, "设备拒绝操作：" + e.getClass().getSimpleName());
        }
    }

    public boolean isMenuKey(KeyEvent e) {
        return false;
    }
}

class OdinAdapter extends AndroidAdapter {
    @Override
    public InterpolationAdapter interpolation() {
        return InterpolationAdapter.qnn(true);
    }

    OdinAdapter(Context c) {
        super(c);
    }

    public String name() {
        return "Odin · Android";
    }

    public String[] fpsOptions() {
        android.hardware.display.DisplayManager dm =
                context.getSystemService(android.hardware.display.DisplayManager.class);
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        boolean mode120 = false;
        if (d != null)
            for (Display.Mode m : d.getSupportedModes())
                if (Math.abs(m.getRefreshRate() - 120) < 1) mode120 = true;
        return mode120 ? new String[] {"不限制", "30", "60", "120"} : new String[] {"不限制", "30", "60"};
    }

    public boolean isMenuKey(KeyEvent e) {
        InputDevice d = e.getDevice();
        return e.getKeyCode() == KeyEvent.KEYCODE_BACK
                && d != null
                && (d.getName().contains("Xbox") || d.getName().equals("Odin Controller"));
    }
    // OEM frequency/fan calls remain unsupported until their bridge contract is verified.
}
