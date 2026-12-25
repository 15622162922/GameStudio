package studio.handheld.sidebar;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Activates the Odin 3 Portal cDSP through the OEM PServerBinder service (uid 0).
 * Only a fixed, packaged script is executed; callers cannot supply commands or paths.
 */
final class OdinCdspActivator {
    private static final String TAG = "OdinNpu";
    static final String SOC = "CQ8725S";
    static final String KERNEL = "6.6.87-android15-8-maybe-dirty-4k";
    static final String MODULE_SHA = "a06279d165713227cb8ee0e36967ccb83309278d814de34979953e5253815c1c";
    private static final String MODULE_ASSET = "npu/enable_cdsp_own.ko";
    private static final String SCRIPT_ASSET = "npu/odincdsp-activate.sh";
    private static final String MODULE_NAME = "enable_cdsp_own.ko";
    private static final String SCRIPT_NAME = "odincdsp-activate.sh";
    private static final String LOG_NAME = "odincdsp-result.log";
    private static final long BEGIN_TIMEOUT_MS = 15000;
    private static final long RESULT_TIMEOUT_MS = 40000;
    private static final long POLL_MS = 200;
    private static final int PSERVER_MAX_COMMAND_BYTES = 255;
    private static final int MAX_LOG_BYTES = 64 * 1024;
    private static final Object LOCK = new Object();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(run -> {
        Thread thread = new Thread(run, "OdinCdsp");
        thread.setDaemon(true);
        return thread;
    });

    private static volatile Context app;
    private static volatile boolean activating;
    private static volatile String lastError = "";

    private OdinCdspActivator() {}

    static void attach(Context context) {
        Context application = context.getApplicationContext();
        app = application != null ? application : context;
    }

    static boolean supported() {
        return Build.SOC_MODEL != null && SOC.equalsIgnoreCase(Build.SOC_MODEL.trim());
    }

    static boolean isActivating() {
        return activating;
    }

    static String lastError() {
        return lastError;
    }

    static boolean start() {
        final Context context = app;
        synchronized (LOCK) {
            if (!supported()) {
                lastError = "此设备不是奥丁 3P（CQ8725S）";
                return false;
            }
            if (context == null) {
                lastError = "应用上下文尚未就绪";
                return false;
            }
            if (activating) return true;
            activating = true;
            lastError = "";
        }
        try {
            WORKER.execute(() -> run(context));
        } catch (RuntimeException rejected) {
            synchronized (LOCK) {
                activating = false;
                lastError = "无法启动后台任务";
            }
            return false;
        }
        return true;
    }

    private static void run(Context context) {
        boolean ok = false;
        String error = "";
        try {
            File dir = new File(context.getCodeCacheDir(), "npu");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建 NPU 脚本目录");
            File module = new File(dir, MODULE_NAME);
            File script = new File(dir, SCRIPT_NAME);
            File log = new File(dir, LOG_NAME);
            ensureModule(context, module);
            ensureScript(context, script);
            String nonce = String.format(Locale.ROOT, "%08x", RANDOM.nextInt());
            String command = "sh " + script.getAbsolutePath() + " " + nonce;
            if (command.getBytes(StandardCharsets.UTF_8).length > PSERVER_MAX_COMMAND_BYTES) {
                throw new IOException("NPU 启动命令超过原厂通道 255 字节上限");
            }
            OdinPeripheralBridge.privileged(command, false);
            String result = awaitResult(log, nonce);
            if ("OK".equals(result)) {
                ok = true;
            } else {
                error = messageFor(result, log);
                Log.w(TAG, "CDSP activation failed: " + result + " log=" + log);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            error = "NPU 启用被中断";
            Log.w(TAG, "CDSP activation interrupted", interrupted);
        } catch (Throwable failure) {
            String message = failure.getMessage();
            error = message == null || message.isEmpty() ? failure.getClass().getSimpleName() : message;
            Log.w(TAG, "CDSP activation error", failure);
        } finally {
            synchronized (LOCK) {
                activating = false;
                lastError = ok ? "" : error;
            }
        }
        FrameCompute.onActivationFinished(ok);
    }

    private static String awaitResult(File log, String nonce) throws InterruptedException {
        long start = SystemClock.elapsedRealtime();
        boolean begun = false;
        long begunAt = 0;
        while (true) {
            String text = readLog(log);
            String result = parseResult(text, nonce);
            if (result != null) return result;
            long now = SystemClock.elapsedRealtime();
            if (!begun && text.contains("BEGIN nonce=" + nonce)) {
                begun = true;
                begunAt = now;
            }
            if (!begun) {
                if (now - start > BEGIN_TIMEOUT_MS) return "NO_START";
            } else if (now - begunAt > RESULT_TIMEOUT_MS) {
                return "TIMEOUT";
            }
            Thread.sleep(POLL_MS);
        }
    }

    /** Accepts only a RESULT line carrying the run id generated for this attempt. */
    static String parseResult(String text, String nonce) {
        if (text == null || nonce == null || nonce.isEmpty()) return null;
        String mark = "nonce=" + nonce;
        for (String line : text.split("\n")) {
            int idx = line.indexOf("RESULT ");
            if (idx < 0) continue;
            String[] parts = line.substring(idx + 7).trim().split("\\s+");
            boolean match = false;
            for (String part : parts) {
                if (part.equals(mark)) {
                    match = true;
                    break;
                }
            }
            if (!match || parts.length == 0) continue;
            if ("OK".equals(parts[0])) return "OK";
            if ("FAIL".equals(parts[0]) && parts.length > 1) return "FAIL:" + parts[1];
        }
        return null;
    }

    private static String messageFor(String code, File log) {
        String reason;
        if (code == null) {
            reason = "未知错误";
        } else if ("NO_START".equals(code)) {
            reason = "原厂 PServer 没有执行启用脚本（可能无权读取应用目录）";
        } else if ("TIMEOUT".equals(code)) {
            reason = "启用 NPU 超时，请查看日志";
        } else if (code.startsWith("FAIL:")) {
            String failure = code.substring(5);
            switch (failure) {
                case "NOT_ROOT": reason = "原厂服务未以 root 身份执行"; break;
                case "NO_BOOT_ID": reason = "无法读取本次开机标识"; break;
                case "WRONG_MODEL": reason = "芯片不是奥丁 3P（CQ8725S）"; break;
                case "WRONG_KERNEL": reason = "内核版本不符，未加载模块"; break;
                case "MODULE_LOADED": reason = "模块已加载但 NPU 未运行，本次不再重复加载"; break;
                case "ALREADY_TRIED": reason = "本次开机已尝试过启用 NPU，未重复加载"; break;
                case "MISSING_MODULE": reason = "NPU 模块文件缺失"; break;
                case "BAD_HASH":
                case "COPY_HASH": reason = "NPU 模块校验失败"; break;
                case "COPY_FAILED": reason = "无法复制 NPU 模块到临时目录"; break;
                case "INSMOD_FAILED": reason = "NPU 模块加载后未进入 running 状态"; break;
                case "NODE_MISSING": reason = "未找到 /dev/fastrpc-cdsp"; break;
                case "CHMOD_FAILED": reason = "无法设置 /dev/fastrpc-cdsp 权限"; break;
                case "RPCD_NOT_RUNNING": reason = "vendor.cdsprpcd 未启动"; break;
                case "BUSY": reason = "NPU 正在启用中"; break;
                case "WORKDIR": reason = "无法准备 NPU 临时目录"; break;
                default: reason = "启用 NPU 失败（" + failure + "）"; break;
            }
        } else {
            reason = "启用 NPU 失败（" + code + "）";
        }
        return reason + "（日志：" + log.getAbsolutePath() + "）";
    }

    private static void ensureModule(Context context, File dest) throws Exception {
        if (dest.isFile() && MODULE_SHA.equals(sha256(dest))) return;
        File tmp = new File(dest.getParentFile(), MODULE_NAME + ".tmp");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = context.getAssets().open(MODULE_ASSET);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
            }
        }
        String actual = hex(digest.digest());
        if (!MODULE_SHA.equals(actual)) {
            discard(tmp);
            throw new IOException("内置 NPU 模块校验失败");
        }
        replace(tmp, dest);
    }

    private static void ensureScript(Context context, File dest) throws Exception {
        byte[] expected;
        try (InputStream in = context.getAssets().open(SCRIPT_ASSET)) {
            expected = readAll(in);
        }
        if (dest.isFile() && dest.length() == expected.length) {
            try (InputStream in = new FileInputStream(dest)) {
                if (Arrays.equals(expected, readAll(in))) return;
            } catch (IOException ignored) {
                // Fall through and rewrite the packaged script.
            }
        }
        File tmp = new File(dest.getParentFile(), SCRIPT_NAME + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(expected);
        }
        replace(tmp, dest);
    }

    private static void replace(File tmp, File dest) throws IOException {
        if (dest.exists() && !dest.delete()) {
            discard(tmp);
            throw new IOException("无法更新 NPU 文件");
        }
        if (!tmp.renameTo(dest)) {
            discard(tmp);
            throw new IOException("无法写入 NPU 文件");
        }
    }

    private static void discard(File file) {
        if (!file.delete()) file.deleteOnExit();
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) digest.update(buffer, 0, read);
        }
        return hex(digest.digest());
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return out.toString();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        return out.toByteArray();
    }

    private static String readLog(File file) {
        if (file == null || !file.isFile()) return "";
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) > 0 && out.size() < MAX_LOG_BYTES) {
                out.write(buffer, 0, Math.min(read, MAX_LOG_BYTES - out.size()));
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException | SecurityException ignored) {
            return "";
        }
    }
}
