package studio.handheld.sidebar;

import android.os.*;
import android.provider.Settings;
import android.graphics.Color;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Fixed OEM operations only. No caller-supplied paths, binder codes or shell text. */
final class OdinPeripheralBridge {
    static final String MURA = "/sys/class/enhance_color_class/enhance_color_device/enhance_color";
    private static Object settingsProvider;
    private static final Binder settingsToken = new Binder();

    private static Bundle settingsCall(String method, String key, String value) throws Exception {
        if (settingsProvider == null) {
            Object am =
                    Class.forName("android.app.ActivityManager")
                            .getMethod("getService")
                            .invoke(null);
            Object holder =
                    Class.forName("android.app.IActivityManager")
                            .getMethod(
                                    "getContentProviderExternal",
                                    String.class,
                                    int.class,
                                    IBinder.class,
                                    String.class)
                            .invoke(am, "settings", 0, settingsToken, "odin-peripheral");
            settingsProvider = holder.getClass().getField("provider").get(holder);
        }
        Bundle args = new Bundle();
        args.putInt("_user", 0);
        if (value != null) args.putString("value", value);
        return (Bundle)
                Class.forName("android.content.IContentProvider")
                        .getMethod(
                                "call",
                                android.content.AttributionSource.class,
                                String.class,
                                String.class,
                                String.class,
                                Bundle.class)
                        .invoke(
                                settingsProvider,
                                new android.content.AttributionSource.Builder(2000)
                                        .setPackageName("com.android.shell")
                                        .build(),
                                "settings",
                                method,
                                key,
                                args);
    }

    private static int resource(String name, int fallback) {
        int id = ShellBridge.context.getResources().getIdentifier(name, "integer", "android");
        return id == 0 ? fallback : ShellBridge.context.getResources().getInteger(id);
    }

    private static String system(String k, String fallback) throws Exception {
        Bundle b = settingsCall("GET_system", k, null);
        String value = b == null ? null : b.getString("value");
        return value == null ? fallback : value;
    }

    private static void setting(String k, String v) throws Exception {
        settingsCall("PUT_system", k, v);
        if (!v.equals(system(k, null))) throw new IOException("系统设置未回读: " + k);
    }

    private static void node(String p, String value) throws Exception {
        try (FileOutputStream out = new FileOutputStream(p)) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String privileged(String command) throws Exception {
        return privileged(command, true);
    }

    static String privileged(String command, boolean expectReply) throws Exception {
        IBinder binder =
                (IBinder)
                        Class.forName("android.os.ServiceManager")
                                .getMethod("getService", String.class)
                                .invoke(null, "PServerBinder");
        if (binder == null) throw new IOException("原厂 PServer 不可用");
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeStringArray(new String[] {command, expectReply ? "1" : "0"});
            if (!binder.transact(0, in, out, 0)) throw new IOException("原厂服务拒绝请求");
            if (!expectReply) return "";
            byte[] b = out.createByteArray();
            return b == null ? "" : new String(b, StandardCharsets.UTF_8);
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    static JSONObject rgb() throws Exception {
        if (!new File("/sys/class/sn3112l/led/brightness").exists())
            throw new UnsupportedOperationException("此设备没有 sn3112 摇杆灯");
        String[] colors = system("joystick_led_light_picker_color", "#2BE0D8,#2BE0D8").split(","),
                on = system("joystick_light_enabled", "0,0").split(",");
        return new JSONObject()
                .put("left", colors[0])
                .put("right", colors[1])
                .put("leftEnabled", on[0].equals("1"))
                .put("rightEnabled", on[1].equals("1"))
                .put(
                        "brightness",
                        Math.round(
                                Float.parseFloat(system("led_light_brightness_percent", "0.5"))
                                        * 100))
                .put("effect", on[0].equals("0") && on[1].equals("0") ? "关闭" : "常亮")
                .put("zones", new JSONArray(Arrays.asList("left", "right")))
                .put("supportedEffects", new JSONArray(Arrays.asList("常亮", "关闭")))
                .put("readbackBasis", "OEM Settings; LED driver has no color readback")
                .put("hardwareReadback", false)
                .put("breathSupported", false)
                .put("sideStripSupported", false);
    }

    static JSONObject rgb(JSONObject args) throws Exception {
        JSONObject s = rgb();
        String left = args.optString("left", s.getString("left")),
                right = args.optString("right", s.getString("right"));
        if (!left.matches("#[0-9a-fA-F]{6}") || !right.matches("#[0-9a-fA-F]{6}"))
            throw new IllegalArgumentException("RGB 须为 #RRGGBB");
        int brightness = args.optInt("brightness", s.getInt("brightness"));
        if (brightness < 0 || brightness > 100) throw new IllegalArgumentException("亮度须为0–100");
        boolean l = args.optBoolean("leftEnabled", s.getBoolean("leftEnabled")),
                r = args.optBoolean("rightEnabled", s.getBoolean("rightEnabled"));
        if (args.has("effect")) {
            String effect = args.getString("effect");
            if (!Arrays.asList("常亮", "关闭").contains(effect))
                throw new UnsupportedOperationException("尚未验证原厂呼吸协议");
            l = r = effect.equals("常亮");
        }
        for (int i = 0; i < 2; i++) {
            String path = "/sys/class/sn3112" + (i == 0 ? "l" : "r") + "/led/";
            int c = Color.parseColor(i == 0 ? left : right);
            node(path + "enable", (i == 0 ? l : r) ? "1" : "0");
            node(
                    path + "brightness",
                    "1-"
                            + Color.red(c) * brightness / 100
                            + ":"
                            + Color.green(c) * brightness / 100
                            + ":"
                            + Color.blue(c) * brightness / 100);
        }
        setting(
                "joystick_led_light_picker_color",
                left.toUpperCase(Locale.ROOT) + "," + right.toUpperCase(Locale.ROOT));
        setting("led_light_brightness_percent", Float.toString(brightness / 100f));
        setting("joystick_light_enabled", (l ? "1" : "0") + "," + (r ? "1" : "0"));
        return rgb().put("writeAcknowledged", true);
    }

    // Hidden framework service, deliberately used only by the shell-UID OEM adapter.
    @android.annotation.SuppressLint("WrongConstant")
    private static Object colorManager() {
        Object c = ShellBridge.context.getSystemService("color_display");
        if (c == null) throw new IllegalStateException("color_display不可用");
        return c;
    }

    private static Object colorCall(String method, Class<?>[] types, Object... args)
            throws Exception {
        Object c = colorManager();
        return c.getClass().getMethod(method, types).invoke(c, args);
    }

    private static Object colorGet(String method) throws Exception {
        return colorCall(method, new Class<?>[0]);
    }

    private static int saturation = 100;
    private static boolean saturationKnown;

    static JSONObject displayColor() throws Exception {
        boolean active = (Boolean) colorGet("isSaturationActivated");
        if (!active) {
            saturation = 100;
            saturationKnown = true;
        }
        int[] modes =
                ShellBridge.context
                        .getResources()
                        .getIntArray(
                                ShellBridge.context
                                        .getResources()
                                        .getIdentifier(
                                                "config_availableColorModes", "array", "android"));
        JSONArray supported = new JSONArray();
        for (int m : modes) supported.put(m);
        if (supported.length() == 0) supported.put(colorGet("getColorMode"));
        return new JSONObject()
                .put("nightActive", colorGet("isNightDisplayActivated"))
                .put("temperature", colorGet("getNightDisplayColorTemperature"))
                .put("minTemperature", resource("config_nightDisplayColorTemperatureMin", 2596))
                .put("maxTemperature", resource("config_nightDisplayColorTemperatureMax", 4082))
                .put("saturation", saturationKnown ? saturation : JSONObject.NULL)
                .put("saturationActive", active)
                .put(
                        "saturationBasis",
                        saturationKnown
                                ? "color_display command + activation readback"
                                : "unavailable: changed outside host")
                .put("colorMode", colorGet("getColorMode"))
                .put("supportedColorModes", supported)
                .put("muraFilter", ShellBridge.read(MURA).equals("1"))
                .put("muraLabel", "OLED Mura 滤镜")
                .put("independentRgbSupported", false)
                .put("contrastSupported", false);
    }

    static JSONObject displayColor(JSONObject a) throws Exception {
        JSONObject before = displayColor();
        if (a.has("temperature")) {
            int k = a.getInt("temperature");
            if (k < before.getInt("minTemperature") || k > before.getInt("maxTemperature"))
                throw new IllegalArgumentException("超出原厂色温范围");
            if (Boolean.FALSE.equals(
                    colorCall("setNightDisplayColorTemperature", new Class<?>[] {int.class}, k)))
                throw new IOException("色温设置失败");
        }
        if (a.has("nightActive")
                && Boolean.FALSE.equals(
                        colorCall(
                                "setNightDisplayActivated",
                                new Class<?>[] {boolean.class},
                                a.getBoolean("nightActive")))) throw new IOException("护眼模式设置失败");
        if (a.has("saturation")) {
            int value = a.getInt("saturation");
            if (value < 0 || value > 100) throw new IllegalArgumentException("系统饱和度范围0–100");
            ShellBridge.command("cmd", "color_display", "set-saturation", Integer.toString(value));
            saturation = value;
            saturationKnown = true;
        }
        if (a.has("colorMode")) {
            int mode = a.getInt("colorMode");
            JSONArray supported = before.getJSONArray("supportedColorModes");
            boolean found = false;
            for (int i = 0; i < supported.length(); i++) found |= supported.getInt(i) == mode;
            if (!found) throw new UnsupportedOperationException("不支持此显示色彩模式");
            colorCall("setColorMode", new Class<?>[] {int.class}, mode);
        }
        if (a.has("muraFilter")) {
            boolean on = a.getBoolean("muraFilter");
            privileged("echo 0x" + (on ? "1" : "0") + " > " + MURA);
            if (!ShellBridge.read(MURA).equals(on ? "1" : "0"))
                throw new IOException("Mura 滤镜未通过回读");
        }
        return displayColor();
    }

    static JSONObject performance() throws Exception {
        return new JSONObject()
                .put(
                        "mode",
                        system("performance_mode", null) == null
                                ? JSONObject.NULL
                                : system("performance_mode", null))
                .put("writable", false)
                .put("reason", "本机 PreformanceProvider 为无实现接口，未发现可验证的原厂模式切换通道");
    }
}
