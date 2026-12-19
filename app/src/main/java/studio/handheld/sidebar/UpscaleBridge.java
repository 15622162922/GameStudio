package studio.handheld.sidebar;

import android.os.*;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;

/** Shell-side downscale lease. The independent guardian also reads this journal. */
final class UpscaleBridge {
    static final AtomicFile JOURNAL =
            new AtomicFile(new File("/data/local/tmp/sidebar-upscale-lease.json"));
    static JSONObject lease;
    static int samples;

    static synchronized void save() throws Exception {
        FileOutputStream out = JOURNAL.startWrite();
        try {
            out.write(lease.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            JOURNAL.finishWrite(out);
        } catch (Exception e) {
            JOURNAL.failWrite(out);
            throw e;
        }
    }

    static synchronized JSONObject prepare(String pkg, double ratio) throws Exception {
        if (!pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
                || pkg.equals("studio.handheld.sidebar")
                || !java.util.Arrays.asList(.5, .7, .9).contains(ratio))
            throw new IllegalArgumentException("无效超分参数");
        if (lease == null || !pkg.equals(lease.optString("package"))) {
            restore();
            lease =
                    new JSONObject()
                            .put("package", pkg)
                            .put("fps", fps(pkg))
                            .put("mode", gameMode(pkg));
        }
        lease.put("pid", android.os.Process.myPid())
                .put("deadline", SystemClock.elapsedRealtime() + 12000)
                .put("ratio", ratio);
        save();
        ShellBridge.command(
                "cmd",
                "game",
                "set",
                "--downscale",
                Double.toString(ratio),
                "--fps",
                fps(pkg),
                pkg);
        String config = ShellBridge.command("cmd", "game", "list-configs", pkg);
        if (!config.contains("Scaling:" + ratio)) throw new IOException("降分配置未获确认: " + config);
        return evidence(pkg).put("configuration", config);
    }

    static synchronized JSONObject heartbeat() throws Exception {
        if (lease == null) throw new IOException("超分租约已过期");
        lease.put("deadline", SystemClock.elapsedRealtime() + 7000);
        save();
        return ++samples % 3 == 0 ? evidence(lease.getString("package")) : new JSONObject();
    }

    static synchronized void restore() throws Exception {
        if (lease == null && JOURNAL.getBaseFile().exists())
            lease = new JSONObject(new String(JOURNAL.readFully(), StandardCharsets.UTF_8));
        if (lease == null) return;
        String pkg = lease.getString("package"), currentFps = fps(pkg), modeBefore = gameMode(pkg);
        ShellBridge.command(
                "cmd", "game", "set", "--downscale", "disable", "--fps", currentFps, pkg);
        String config = ShellBridge.command("cmd", "game", "list-configs", pkg);
        if (!config.contains("Scaling:-1.0")) throw new IOException("降分恢复未获确认: " + config);
        String restoreMode =
                !modeBefore.equals("4")
                        ? modeBefore
                        : currentFps.equals(lease.optString("fps"))
                                ? lease.optString("mode", "4")
                                : "4";
        if (!restoreMode.equals("4")) ShellBridge.command("cmd", "game", "mode", restoreMode, pkg);
        lease = null;
        JOURNAL.delete();
    }

    static String fps(String pkg) throws Exception {
        Matcher m =
                Pattern.compile("Game Mode:4[^}]*?Fps:([0-9]*)")
                        .matcher(ShellBridge.command("cmd", "game", "list-configs", pkg));
        return m.find() && !m.group(1).isEmpty() ? m.group(1) : "0";
    }

    static String gameMode(String pkg) throws Exception {
        String text = ShellBridge.command("cmd", "game", "list-modes", pkg);
        Matcher m =
                Pattern.compile("current mode: (standard|performance|battery|custom|[1-4])")
                        .matcher(text);
        if (!m.find()) throw new IOException("无法识别当前 GameManager 模式");
        switch (m.group(1)) {
            case "standard":
                return "1";
            case "performance":
                return "2";
            case "battery":
                return "3";
            case "custom":
                return "4";
            default:
                return m.group(1);
        }
    }

    static synchronized void setFps(String pkg, int value) throws Exception {
        if (lease != null && pkg.equals(lease.optString("package")))
            ShellBridge.command(
                    "cmd",
                    "game",
                    "set",
                    "--fps",
                    Integer.toString(value),
                    "--downscale",
                    Double.toString(lease.getDouble("ratio")),
                    pkg);
        else ShellBridge.command("cmd", "game", "set", "--fps", Integer.toString(value), pkg);
    }

    static JSONObject evidence(String pkg) throws Exception {
        if (!pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
            throw new IllegalArgumentException("无效包名");
        String dump = ShellBridge.command("dumpsys", "SurfaceFlinger");
        // Android 15 composition-engine active, buffered layer transform; never infer
        // actual resolution from GameManager's desired configuration alone.
        Pattern p =
                Pattern.compile(
                        "(?m)^  Layer \\[\\d+\\] ([^\\r\\n]*"
                                + Pattern.quote(pkg)
                                + "/[^\\r"
                                + "\\n"
                                + "]*)[\\r"
                                + "\\n"
                                + "]+\\s*visible reason= buffer=[^\\r"
                                + "\\n"
                                + "]+[\\r"
                                + "\\n"
                                + "]+\\s*bounds=([^\\r"
                                + "\\n"
                                + "]+)");
        Matcher m = p.matcher(dump);
        double ratio = 1;
        String layer = "", transform = "";
        while (m.find()) {
            String name = m.group(1);
            // Do not let the full-size Activity or a capture clone hide a smaller game SurfaceView.
            if (m.group().contains("mirrored from")
                    || (layer.startsWith("SurfaceView[") && !name.startsWith("SurfaceView[")))
                continue;
            String t = m.group(2);
            Matcher scale = Pattern.compile("scale x=([0-9.]+) y=([0-9.]+)").matcher(t);
            double found = 1;
            if (scale.find()) {
                double x = Double.parseDouble(scale.group(1)),
                        y = Double.parseDouble(scale.group(2));
                if (Math.abs(x - y) < .01 && x >= 1 && x <= 3.4) found = 1 / x;
                else continue;
            }
            layer = m.group(1);
            transform = t;
            ratio = found;
        }
        return new JSONObject()
                .put("actualRatio", ratio)
                .put("layer", layer)
                .put("transform", transform)
                .put("verified", !layer.isEmpty());
    }

    static void guardianCheck() throws Exception {
        if (!JOURNAL.getBaseFile().exists()) return;
        JSONObject j = new JSONObject(new String(JOURNAL.readFully(), StandardCharsets.UTF_8));
        if (SystemClock.elapsedRealtime() > j.getLong("deadline")
                || !new File("/proc/" + j.getInt("pid")).exists()) restore();
    }

    static void start() {
        try {
            restore();
        } catch (Exception e) {
            android.util.Log.e("UpscaleLease", "recovery", e);
        }
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
                .scheduleWithFixedDelay(
                        () -> {
                            try {
                                synchronized (UpscaleBridge.class) {
                                    if (lease != null
                                            && (SystemClock.elapsedRealtime()
                                                            > lease.optLong("deadline")
                                                    || !ShellBridge.context
                                                            .getSystemService(PowerManager.class)
                                                            .isInteractive())) restore();
                                }
                            } catch (Exception e) {
                                android.util.Log.e("UpscaleLease", "restore", e);
                            }
                        },
                        1,
                        1,
                        java.util.concurrent.TimeUnit.SECONDS);
    }
}
