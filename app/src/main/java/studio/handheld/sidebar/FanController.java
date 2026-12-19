package studio.handheld.sidebar;

import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.nio.file.*;

/** Helper-side lease and recovery journal survive UI death and helper restart. */
final class FanController {
    static final File journal = new File("/data/local/tmp/sidebar-fan-restore.json");
    static int[] points;
    static long lease, lastWrite;
    static int applied = -1;
    static String error = "";
    static JSONObject original;

    static synchronized JSONObject configure(JSONObject in) throws Exception {
        if (!android.os.Build.MODEL.toLowerCase(java.util.Locale.ROOT).contains("odin")
                || !new File("/sys/class/gpio5_pwm2/period").exists())
            throw new IllegalStateException("此设备尚无风扇适配");
        if (!in.optBoolean("enabled")) {
            restore();
            return status();
        }
        if (!FanGuardian.available())
            throw new IllegalStateException("风扇恢复守护未连接，请重新运行 activate-usb.ps1");
        FanGuardian.touch();
        JSONArray values = in.getJSONArray("points");
        if (values.length() != 5) throw new IllegalArgumentException("需要5个温度点");
        int[] next = new int[5];
        for (int i = 0; i < 5; i++) {
            next[i] = values.getInt(i);
            if (next[i] < 30 || next[i] > 50 || (i > 0 && next[i] < next[i - 1]))
                throw new IllegalArgumentException("风扇范围30–50%，曲线须单调");
        }
        if (original == null) {
            original =
                    new JSONObject()
                            .put(
                                    "mode",
                                    ShellBridge.command("settings", "get", "system", "fan_mode")
                                            .trim())
                            .put(
                                    "speed",
                                    ShellBridge.command("settings", "get", "system", "fan_speed")
                                            .trim());
            try (FileWriter w = new FileWriter(journal)) {
                w.write(original.toString());
            }
        }
        points = next;
        lease = SystemClock.elapsedRealtime() + 7000;
        update();
        return status();
    }

    static synchronized JSONObject status() throws Exception {
        return new JSONObject()
                .put("active", points != null)
                .put("duty", ShellBridge.read("/sys/class/gpio5_pwm2/duty"))
                .put("period", ShellBridge.read("/sys/class/gpio5_pwm2/period"))
                .put("rpm", ShellBridge.read("/sys/class/gpio5_pwm2/speed"))
                .put("error", error)
                .put("min", 30)
                .put("max", 50)
                .put(
                        "leaseRemainingMs",
                        points == null ? 0 : Math.max(0, lease - SystemClock.elapsedRealtime()))
                .put("points", points == null ? JSONObject.NULL : new JSONArray(points));
    }

    static synchronized void heartbeat() {
        if (points != null) lease = SystemClock.elapsedRealtime() + 7000;
    }

    static synchronized void update() {
        if (points == null) return;
        try {
            if (original != null && !journal.exists()) {
                restore();
                error = "独立守护已交回原厂";
                return;
            }
            if (!FanGuardian.available()) throw new IllegalStateException("恢复守护失联，交回原厂控制");
            FanGuardian.touch();
            if (SystemClock.elapsedRealtime() > lease
                    || !ShellBridge.context
                            .getSystemService(android.os.PowerManager.class)
                            .isInteractive()) {
                restore();
                return;
            }
            float temp = Float.parseFloat(ShellBridge.chipTemp()) / 1000;
            if (temp < 0 || temp >= 80) throw new IllegalStateException("温度无效或超出曲线范围，交回原厂控制");
            float pos = Math.max(0, Math.min(4, (temp - 40) / 10));
            int left = Math.min(3, (int) pos);
            int percent =
                    Math.round(points[left] + (points[left + 1] - points[left]) * (pos - left));
            if (applied >= 0 && Math.abs(applied - percent) < 2) return;
            if (applied > percent && SystemClock.elapsedRealtime() - lastWrite < 4000) return;
            int period = Integer.parseInt(ShellBridge.read("/sys/class/gpio5_pwm2/period"));
            if (period != 50000) throw new IllegalStateException("风扇周期与验证值不符");
            ShellBridge.command(
                    "settings",
                    "put",
                    "system",
                    "fan_speed",
                    String.valueOf(period * percent / 100));
            ShellBridge.command("settings", "put", "system", "fan_mode", "6");
            applied = percent;
            lastWrite = SystemClock.elapsedRealtime();
            error = "";
        } catch (Exception e) {
            error = e.getMessage();
            try {
                restore();
            } catch (Exception recovery) {
                error += "; 恢复失败: " + recovery;
            }
        }
    }

    static synchronized void restore() throws Exception {
        points = null;
        applied = -1;
        if (original == null && journal.exists())
            original =
                    new JSONObject(
                            new String(
                                    Files.readAllBytes(journal.toPath()),
                                    java.nio.charset.StandardCharsets.UTF_8));
        if (original == null) return;
        String speed = original.getString("speed"), mode = original.getString("mode");
        if (speed.equals("null")) ShellBridge.command("settings", "delete", "system", "fan_speed");
        else ShellBridge.command("settings", "put", "system", "fan_speed", speed);
        ShellBridge.command("settings", "put", "system", "fan_mode", mode);
        if (!ShellBridge.command("settings", "get", "system", "fan_mode").trim().equals(mode))
            throw new IOException("风扇模式恢复回读不符");
        original = null;
        journal.delete();
    }

    static void start() {
        try {
            restore();
        } catch (Exception e) {
            error = "启动恢复失败: " + e;
        }
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
                .scheduleWithFixedDelay(
                        () -> update(), 1, 1, java.util.concurrent.TimeUnit.SECONDS);
    }
}
