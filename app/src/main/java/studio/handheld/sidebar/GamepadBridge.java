package studio.handheld.sidebar;

import android.os.*;
import android.view.*;
import org.json.*;
import java.io.*;
import java.util.*;

/** Dedicated, leased uinput controller; process death closes its FD and releases all keys. */
public final class GamepadBridge {
    private static PowerManager hostPower;
    private static boolean monitored;

    // On devices exposing the controller driver directly, run the exact same
    // allowlisted writer under this app's UID. No shell permissions are granted.
    public static synchronized JSONObject local(android.content.Context c, JSONObject q)
            throws Exception {
        if (hostPower == null)
            hostPower = c.getApplicationContext().getSystemService(PowerManager.class);
        if (!monitored) {
            start();
            monitored = true;
        }
        switch (q.getString("op")) {
            case "input-open":
                return open();
            case "input-event":
                return event(q);
            case "input-heartbeat":
                return heartbeat();
            case "input-close":
                close();
                return state();
            default:
                throw new IllegalArgumentException("Unsupported controller operation");
        }
    }

    private static boolean interactive() {
        return (hostPower != null
                        ? hostPower
                        : ShellBridge.context.getSystemService(PowerManager.class))
                .isInteractive();
    }

    static java.lang.Process process;
    static BufferedWriter writer;
    static long lease;
    static int virtualId = -1;
    static String error = "";
    static final String NAME = "Odin Plugin Gamepad";
    static final Map<Integer, Integer> codes = new HashMap<>();

    // The virtual pad uses Android Generic.kl: DPAD is KEY_UP/DOWN/LEFT/RIGHT, not BTN_DPAD_*.
    static {
        int[][] pairs = {
            {96, 304}, {97, 305}, {98, 306}, {101, 309}, {99, 307}, {100, 308}, {102, 310},
            {103, 311}, {104, 312}, {105, 313}, {106, 317}, {107, 318}, {108, 315}, {109, 314},
            {19, 103}, {20, 108}, {21, 105}, {22, 106}
        };
        for (int[] p : pairs) codes.put(p[0], p[1]);
    }

    static void write(JSONObject j) throws Exception {
        writer.write(j.toString());
        writer.newLine();
        writer.flush();
    }

    static synchronized JSONObject open() throws Exception {
        if (process != null
                && process.isAlive()
                && virtualId >= 0
                && InputDevice.getDevice(virtualId) != null) {
            lease = SystemClock.elapsedRealtime() + 3000;
            return state();
        }
        close();
        process = new ProcessBuilder("/system/bin/uinput", "-").redirectErrorStream(true).start();
        writer =
                new BufferedWriter(
                        new OutputStreamWriter(
                                process.getOutputStream(),
                                java.nio.charset.StandardCharsets.UTF_8));
        final java.lang.Process current = process;
        new Thread(
                        () -> {
                            try (BufferedReader r =
                                    new BufferedReader(
                                            new InputStreamReader(current.getInputStream()))) {
                                String s;
                                while ((s = r.readLine()) != null)
                                    android.util.Log.d("OdinUinput", s);
                            } catch (Exception ignored) {
                            }
                        },
                        "odin-uinput-log")
                .start();
        write(
                new JSONObject()
                        .put("id", 1)
                        .put("command", "register")
                        .put("name", NAME)
                        .put("vid", 4660)
                        .put("pid", 22136)
                        .put("bus", "usb")
                        .put(
                                "configuration",
                                new JSONArray()
                                        .put(
                                                new JSONObject()
                                                        .put("type", 100)
                                                        .put(
                                                                "data",
                                                                new JSONArray(Arrays.asList(1))))
                                        .put(
                                                new JSONObject()
                                                        .put("type", 101)
                                                        .put(
                                                                "data",
                                                                new JSONArray(codes.values())))));
        for (int i = 0; i < 50 && process.isAlive(); i++) {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d != null && NAME.equals(d.getName())) {
                    virtualId = id;
                    lease = SystemClock.elapsedRealtime() + 3000;
                    error = "";
                    return state();
                }
            }
            Thread.sleep(20);
        }
        close();
        throw new IOException("uinput 手柄注册未获系统确认");
    }

    static synchronized JSONObject event(JSONObject a) throws Exception {
        if (process == null || !process.isAlive() || virtualId < 0)
            throw new IOException("虚拟手柄未连接");
        if (!interactive()) {
            close();
            throw new IOException("息屏停止按键注入");
        }
        long issued = a.getLong("issuedAt");
        if (Math.abs(SystemClock.uptimeMillis() - issued) > 350) throw new IOException("按键请求过期");
        Integer linux = codes.get(a.getInt("key"));
        int value = a.getInt("value");
        if (linux == null || value < 0 || value > 1) throw new IllegalArgumentException("非安全手柄事件");
        write(new JSONObject().put("id", 1).put("command", "updatetimebase"));
        write(
                new JSONObject()
                        .put("id", 1)
                        .put("command", "inject")
                        .put("events", new JSONArray(Arrays.asList(1, linux, value, 0, 0, 0))));
        lease = SystemClock.elapsedRealtime() + 3000;
        return state();
    }

    static synchronized JSONObject state() throws Exception {
        return new JSONObject()
                .put("connected", process != null && process.isAlive() && virtualId >= 0)
                .put("deviceId", virtualId)
                .put("route", "uinput")
                .put("error", error.isEmpty() ? JSONObject.NULL : error);
    }

    static synchronized JSONObject heartbeat() throws Exception {
        if (process != null) lease = SystemClock.elapsedRealtime() + 3000;
        return state();
    }

    static synchronized void close() {
        try {
            if (writer != null) writer.close();
        } catch (Exception ignored) {
        }
        writer = null;
        if (process != null) {
            process.destroy();
            process = null;
        }
        virtualId = -1;
    }

    static void start() {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
                .scheduleWithFixedDelay(
                        () -> {
                            synchronized (GamepadBridge.class) {
                                if (process != null
                                        && (SystemClock.elapsedRealtime() > lease
                                                || !interactive())) close();
                            }
                        },
                        250,
                        250,
                        java.util.concurrent.TimeUnit.MILLISECONDS);
    }
}
