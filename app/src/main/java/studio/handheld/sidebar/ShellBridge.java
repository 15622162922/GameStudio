package studio.handheld.sidebar;

import android.net.*;
import android.content.*;
import android.net.wifi.*;
import android.bluetooth.*;
import android.os.*;
import org.json.*;
import java.io.*;
import java.util.*;

/** USB-activated, shell-UID helper. Peer UID pins both sides; no arbitrary command endpoint. */
public class ShellBridge {
    static final String SOCKET = "studio.handheld.sidebar.bridge.v1";
    static Context context;

    public static JSONObject request(JSONObject request) throws Exception {
        try (LocalSocket socket = new LocalSocket()) {
            socket.connect(
                    new LocalSocketAddress(
                            request.optString("op").startsWith("haptic-")
                                    ? SOCKET + ".haptics"
                                    : request.optString("op").startsWith("input-")
                                            ? SOCKET + ".input"
                                            : SOCKET));
            socket.setSoTimeout(6500);
            if (socket.getPeerCredentials().getUid() != 2000)
                throw new SecurityException("辅助服务身份不符");
            new DataOutputStream(socket.getOutputStream()).writeUTF(request.toString());
            return new JSONObject(new DataInputStream(socket.getInputStream()).readUTF());
        }
    }

    public static void main(String[] args) throws Exception {
        if (android.os.Process.myUid() != 2000) throw new SecurityException("shell only");
        if (args.length == 2 && args[0].equals("--request-file")) {
            System.out.println(
                    request(
                            new JSONObject(
                                    new String(
                                            java.nio.file.Files.readAllBytes(
                                                    java.nio.file.Paths.get(args[1])),
                                            java.nio.charset.StandardCharsets.UTF_8))));
            return;
        }
        int uid = Integer.parseInt(args[0]);
        Looper.prepareMainLooper();
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("systemMain").invoke(null);
        Context system = (Context) at.getMethod("getSystemContext").invoke(thread);
        context = system.createPackageContext("com.android.shell", 0);
        try {
            Class<?> manager = Class.forName("android.os.BluetoothServiceManager");
            Class.forName("android.bluetooth.BluetoothFrameworkInitializer")
                    .getMethod("setBluetoothServiceManager", manager)
                    .invoke(null, manager.getConstructor().newInstance());
        } catch (Exception e) {
            System.err.println("Bluetooth initialization: " + e);
        }
        startHapticChannel(uid);
        startInputChannel(uid);
        GamepadBridge.start();
        FanController.start();
        GenerationBridge.start();
        UpscaleBridge.start();
        LocalServerSocket server = new LocalServerSocket(SOCKET);
        new Thread(
                        () -> {
                            while (true) {
                                try (LocalSocket client = server.accept()) {
                                    if (client.getPeerCredentials().getUid() != uid
                                            && client.getPeerCredentials().getUid() != 2000)
                                        continue;
                                    client.setSoTimeout(6500);
                                    JSONObject out;
                                    try {
                                        out =
                                                handle(
                                                        new JSONObject(
                                                                new DataInputStream(
                                                                                client
                                                                                        .getInputStream())
                                                                        .readUTF()));
                                        out.put("ok", true);
                                    } catch (Throwable e) {
                                        out =
                                                new JSONObject()
                                                        .put("ok", false)
                                                        .put(
                                                                "error",
                                                                e.getClass().getSimpleName()
                                                                        + ": "
                                                                        + e.getMessage());
                                    }
                                    new DataOutputStream(client.getOutputStream())
                                            .writeUTF(out.toString());
                                } catch (Exception ignored) {
                                }
                            }
                        },
                        "sidebar-bridge")
                .start();
        Looper.loop();
    }

    static void startHapticChannel(int uid) throws Exception {
        LocalServerSocket listener = new LocalServerSocket(SOCKET + ".haptics");
        new Thread(
                        () -> {
                            while (true) {
                                try (LocalSocket client = listener.accept()) {
                                    if (client.getPeerCredentials().getUid() != uid
                                            && client.getPeerCredentials().getUid() != 2000)
                                        continue;
                                    client.setSoTimeout(1000);
                                    JSONObject out;
                                    try {
                                        JSONObject request =
                                                new JSONObject(
                                                        new DataInputStream(client.getInputStream())
                                                                .readUTF());
                                        String op = request.getString("op");
                                        if (!op.equals("haptic-preview")
                                                && !op.equals("haptic-cancel"))
                                            throw new SecurityException("haptics only");
                                        out = handle(request).put("ok", true);
                                    } catch (Throwable e) {
                                        out =
                                                new JSONObject()
                                                        .put("ok", false)
                                                        .put("error", e.toString());
                                    }
                                    new DataOutputStream(client.getOutputStream())
                                            .writeUTF(out.toString());
                                } catch (Exception ignored) {
                                }
                            }
                        },
                        "odin-haptic-channel")
                .start();
    }

    static void startInputChannel(int uid) throws Exception {
        LocalServerSocket listener = new LocalServerSocket(SOCKET + ".input");
        new Thread(
                        () -> {
                            while (true) {
                                try (LocalSocket client = listener.accept()) {
                                    if (client.getPeerCredentials().getUid() != uid
                                            && client.getPeerCredentials().getUid() != 2000)
                                        continue;
                                    client.setSoTimeout(1000);
                                    JSONObject out;
                                    try {
                                        JSONObject q =
                                                new JSONObject(
                                                        new DataInputStream(client.getInputStream())
                                                                .readUTF());
                                        String op = q.getString("op");
                                        if (op.equals("input-open")) out = GamepadBridge.open();
                                        else if (op.equals("input-event"))
                                            out = GamepadBridge.event(q);
                                        else if (op.equals("input-heartbeat"))
                                            out = GamepadBridge.heartbeat();
                                        else if (op.equals("input-close")) {
                                            GamepadBridge.close();
                                            out = GamepadBridge.state();
                                        } else throw new SecurityException("input only");
                                        out.put("ok", true);
                                    } catch (Exception e) {
                                        out =
                                                new JSONObject()
                                                        .put("ok", false)
                                                        .put("error", e.toString());
                                    }
                                    new DataOutputStream(client.getOutputStream())
                                            .writeUTF(out.toString());
                                } catch (Exception ignored) {
                                }
                            }
                        },
                        "odin-input-channel")
                .start();
    }

    static String command(String... args) throws Exception {
        java.lang.Process p = new ProcessBuilder(args).redirectErrorStream(true).start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread reader =
                new Thread(
                        () -> {
                            try {
                                byte[] b = new byte[4096];
                                int n;
                                while ((n = p.getInputStream().read(b)) != -1) {
                                    if (out.size() < 250000) out.write(b, 0, n);
                                }
                            } catch (Exception ignored) {
                            }
                        });
        reader.start();
        if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("系统命令超时");
        }
        reader.join(1000);
        String result = out.toString("UTF-8");
        if (p.exitValue() != 0 || result.contains("SecurityException"))
            throw new IOException(result.substring(0, Math.min(500, result.length())));
        return result;
    }

    // Runs only under shell UID; permission and hidden-API restrictions are checked by the OS and
    // returned through the protocol.
    @android.annotation.SuppressLint({"MissingPermission", "SoonBlockedPrivateApi"})
    static JSONObject handle(JSONObject in) throws Exception {
        if (android.os.Process.myUid() != 2000) throw new SecurityException("shell only");
        String op = in.getString("op");
        JSONObject out = new JSONObject();
        WifiManager wifi = context.getSystemService(WifiManager.class);
        java.lang.reflect.Field field = WifiManager.class.getDeclaredField("mContext");
        field.setAccessible(true);
        field.set(
                wifi,
                new ContextWrapper(context) {
                    public String getOpPackageName() {
                        return "com.android.shell";
                    }

                    public String getPackageName() {
                        return "com.android.shell";
                    }

                    public android.content.AttributionSource getAttributionSource() {
                        return new android.content.AttributionSource.Builder(2000)
                                .setPackageName("com.android.shell")
                                .build();
                    }
                });
        BluetoothAdapter bt = context.getSystemService(BluetoothManager.class).getAdapter();
        switch (op) {
            case "rgb-status":
                return OdinPeripheralBridge.rgb();
            case "rgb-set":
                return OdinPeripheralBridge.rgb(in);
            case "displayColor-status":
                return OdinPeripheralBridge.displayColor();
            case "displayColor-set":
                return OdinPeripheralBridge.displayColor(in);
            case "performance-status":
                return OdinPeripheralBridge.performance();
            case "fan":
                return FanController.configure(in);
            case "haptic-preview":
                {
                    if (Build.VERSION.SDK_INT < 33)
                        throw new UnsupportedOperationException("受控震动预览需要 Android 13+");
                    int amplitude = in.getInt("amplitude");
                    if (amplitude < 1 || amplitude > 255)
                        throw new IllegalArgumentException("震动强度范围1–255");
                    PowerManager power = context.getSystemService(PowerManager.class);
                    if (!power.isInteractive()
                            || context.getSystemService(android.app.KeyguardManager.class)
                                    .isKeyguardLocked())
                        throw new IllegalStateException("锁屏或息屏不允许震动预览");
                    long issued = in.getLong("issuedAt");
                    if (Math.abs(SystemClock.uptimeMillis() - issued) > 180)
                        throw new IllegalStateException("震动预览请求已过期");
                    Vibrator vibrator = context.getSystemService(Vibrator.class);
                    if (!vibrator.hasVibrator()) throw new IllegalStateException("机身没有震动马达");
                    // Shell owns the existing privileged channel. These flags are only used for
                    // this bounded,
                    // user-requested 55ms preview; never impersonate alarm/accessibility usages or
                    // change Settings.
                    int flags = 0;
                    for (String name :
                            new String[] {
                                "FLAG_BYPASS_INTERRUPTION_POLICY",
                                "FLAG_BYPASS_USER_VIBRATION_INTENSITY_OFF",
                                "FLAG_BYPASS_USER_VIBRATION_INTENSITY_SCALE"
                            }) flags |= VibrationAttributes.class.getField(name).getInt(null);
                    VibrationAttributes attrs =
                            new VibrationAttributes.Builder()
                                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                                    .setFlags(flags, flags)
                                    .build();
                    Vibrator.class
                            .getMethod(
                                    "vibrate",
                                    int.class,
                                    String.class,
                                    VibrationEffect.class,
                                    String.class,
                                    VibrationAttributes.class)
                            .invoke(
                                    vibrator,
                                    android.os.Process.myUid(),
                                    "com.android.shell",
                                    VibrationEffect.createOneShot(55, amplitude),
                                    "OdinPreview",
                                    attrs);
                    boolean vibrating = false;
                    try {
                        java.lang.reflect.Method state = Vibrator.class.getMethod("isVibrating");
                        for (int i = 0; i < 4; i++) {
                            if ((Boolean) state.invoke(vibrator)) {
                                vibrating = true;
                                break;
                            }
                            Thread.sleep(4);
                        }
                    } catch (ReflectiveOperationException ignored) {
                    }
                    return out.put("status", vibrating ? "started" : "requested")
                            .put("vibratingObserved", vibrating)
                            .put("durationMs", 55)
                            .put("amplitude", amplitude)
                            .put("route", "OdinShellPreview");
                }
            case "haptic-cancel":
                context.getSystemService(Vibrator.class).cancel();
                return out.put("status", "cancelled");
            case "fan-status":
                return FanController.status();
            case "telemetry":
                return handle(new JSONObject().put("op", "metrics"))
                        .put("fan", FanController.status())
                        .put("protocol", 2)
                        .put("guardian", FanGuardian.available());
            case "fps-status":
                {
                    String pkg = in.getString("package");
                    if (!pkg.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+"))
                        throw new IllegalArgumentException("包名不合法");
                    return out.put("configuration", command("cmd", "game", "list-configs", pkg))
                            .put("modes", command("cmd", "game", "list-modes", pkg));
                }
            case "heartbeat":
                FanController.heartbeat();
                return out;
            case "upscale-prepare":
                return UpscaleBridge.prepare(in.getString("package"), in.getDouble("ratio"));
            case "upscale-evidence":
                return UpscaleBridge.evidence(in.getString("package"));
            case "upscale-exclude":
                return GenerationBridge.prepare(in.getString("package"), "upscale");
            case "upscale-heartbeat":
                GenerationBridge.heartbeat("upscale");
                return UpscaleBridge.lease == null ? out : UpscaleBridge.heartbeat();
            case "upscale-downscale-off":
                UpscaleBridge.restore();
                return out;
            case "upscale-restart":
                throw new UnsupportedOperationException("请自行重新打开游戏；宿主不会强制重启");
            case "upscale-stop":
                UpscaleBridge.restore();
                GenerationBridge.release("upscale");
                return out;
            case "fg-prepare":
                return GenerationBridge.prepare(in.getString("package"));
            case "fg-heartbeat":
                GenerationBridge.heartbeat("framegen");
                return out;
            case "fg-stop":
                GenerationBridge.release("framegen");
                return out;
            case "frames":
                return FrameSampler.sample(
                        in.getString("package"), in.optBoolean("output"), in.optBoolean("timing"));
            case "ping":
                return out.put("uid", android.os.Process.myUid());
            case "fps":
                {
                    String pkg = in.getString("package");
                    if (!pkg.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+"))
                        throw new IllegalArgumentException("包名不合法");
                    int fps = in.getInt("value");
                    if (!Arrays.asList(0, 30, 60, 120).contains(fps))
                        throw new IllegalArgumentException("帧率不合法");
                    UpscaleBridge.setFps(pkg, fps);
                    String config = command("cmd", "game", "list-configs", pkg);
                    if (!config.contains("fps=" + fps)
                            && !config.contains("fps: " + fps)
                            && !config.contains("Fps:" + fps))
                        throw new IOException("限帧配置未获确认: " + config);
                    return out.put("configuration", config)
                            .put("modes", command("cmd", "game", "list-modes", pkg));
                }
            case "wifi-toggle":
                command(
                        "cmd",
                        "wifi",
                        "set-wifi-enabled",
                        in.getBoolean("enabled") ? "enabled" : "disabled");
                return out.put("requested", true);
            case "bt-toggle":
                command(
                        "cmd",
                        "bluetooth_manager",
                        in.getBoolean("enabled") ? "enable" : "disable");
                return out.put("requested", true);
            case "networks":
                {
                    JSONArray rows = new JSONArray();
                    Set<Integer> seen = new HashSet<>();
                    List<ScanResult> scans = wifi.getScanResults();
                    WifiInfo current = wifi.getConnectionInfo();
                    for (WifiConfiguration conf : wifi.getConfiguredNetworks()) {
                        if (!seen.add(conf.networkId)) continue;
                        String name = conf.SSID;
                        if (name != null && name.startsWith("\"") && name.endsWith("\""))
                            name = name.substring(1, name.length() - 1);
                        int rssi = -127;
                        for (ScanResult sr : scans)
                            if (sr.SSID.equals(name)) rssi = Math.max(rssi, sr.level);
                        rows.put(
                                new JSONObject()
                                        .put("id", conf.networkId)
                                        .put("name", name)
                                        .put("rssi", rssi)
                                        .put(
                                                "connected",
                                                current != null
                                                        && current.getNetworkId()
                                                                == conf.networkId));
                    }
                    return out.put("enabled", wifi.isWifiEnabled()).put("rows", rows);
                }
            case "wifi-connect":
                {
                    int id = in.getInt("id");
                    boolean found = false;
                    for (WifiConfiguration conf : wifi.getConfiguredNetworks())
                        if (conf.networkId == id) found = true;
                    if (!found) throw new IllegalArgumentException("网络不在保存列表");
                    java.lang.reflect.Method method =
                            WifiManager.class.getMethod(
                                    "connect",
                                    int.class,
                                    Class.forName("android.net.wifi.WifiManager$ActionListener"));
                    method.invoke(wifi, id, null);
                    return out.put("requested", true);
                }
            case "bluetooth":
                {
                    JSONArray rows = new JSONArray();
                    if (bt != null)
                        for (BluetoothDevice d : bt.getBondedDevices()) {
                            boolean connected = false;
                            try {
                                connected =
                                        (Boolean)
                                                BluetoothDevice.class
                                                        .getMethod("isConnected")
                                                        .invoke(d);
                            } catch (Exception ignored) {
                            }
                            rows.put(
                                    new JSONObject()
                                            .put("id", d.getAddress())
                                            .put("name", d.getName())
                                            .put("connected", connected));
                        }
                    return out.put("enabled", bt != null && bt.isEnabled()).put("rows", rows);
                }
            case "bt-connect":
                {
                    String address = in.getString("id");
                    BluetoothDevice selected = null;
                    for (BluetoothDevice d : bt.getBondedDevices())
                        if (d.getAddress().equals(address)) selected = d;
                    if (selected == null) throw new IllegalArgumentException("设备未配对");
                    BluetoothDevice.class.getMethod("connect").invoke(selected);
                    return out.put("requested", true);
                }
            case "metrics":
                {
                    return out.put("cpu", read("/proc/stat"))
                            .put("gpu", read("/sys/class/kgsl/kgsl-3d0/gpubusy"))
                            .put("gpuClock", read("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq"))
                            .put(
                                    "cpu0",
                                    read(
                                            "/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq"))
                            .put(
                                    "cpu6",
                                    read(
                                            "/sys/devices/system/cpu/cpufreq/policy6/scaling_cur_freq"))
                            .put("chipTemp", chipTemp());
                }
            default:
                throw new IllegalArgumentException("未知请求");
        }
    }

    static String chipTemp() {
        File[] nodes = new File("/sys/class/thermal").listFiles();
        if (nodes != null)
            for (File node : nodes) {
                String type = read(node + "/type");
                if (type.equals("cpu-0-0-0")) return read(node + "/temp");
            }
        return "";
    }

    static String read(String path) {
        try {
            BufferedReader r = new BufferedReader(new FileReader(path));
            String line = r.readLine();
            r.close();
            return line == null ? "" : line;
        } catch (Exception e) {
            return "";
        }
    }
}
