package studio.handheld.sidebar;

import android.os.*;
import android.content.AttributionSource;
import android.view.SurfaceControl;
import org.json.*;
import java.io.*;
import java.nio.file.*;
import java.util.regex.*;

final class GenerationBridge {
    static final String AUTH = "studio.handheld.sidebar.generation";
    static final File journal = new File("/data/local/tmp/sidebar-generation-restore.json");
    static JSONObject original;
    static String error = "";
    private static final java.util.Map<String, Long> outputs = new java.util.HashMap<>();

    static synchronized JSONObject prepare(String pkg) throws Exception {
        if (!pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+"))
            throw new IllegalArgumentException("无效源应用");
        return prepare(pkg, "framegen");
    }

    static synchronized JSONObject prepare(String pkg, String kind) throws Exception {
        if (outputs.isEmpty()) restore();
        Object am =
                Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Class<?> iam = Class.forName("android.app.IActivityManager");
        Binder token = new Binder();
        try {
            Object holder =
                    iam.getMethod(
                                    "getContentProviderExternal",
                                    String.class,
                                    int.class,
                                    IBinder.class,
                                    String.class)
                            .invoke(am, AUTH, 0, token, "sidebar-generation");
            Object provider = holder.getClass().getField("provider").get(holder);
            Bundle b =
                    (Bundle)
                            Class.forName("android.content.IContentProvider")
                                    .getMethod(
                                            "call",
                                            AttributionSource.class,
                                            String.class,
                                            String.class,
                                            String.class,
                                            Bundle.class)
                                    .invoke(
                                            provider,
                                            new AttributionSource.Builder(2000)
                                                    .setPackageName("com.android.shell")
                                                    .build(),
                                            AUTH,
                                            "surface",
                                            kind,
                                            null);
            SurfaceControl surface =
                    (android.os.Build.VERSION.SDK_INT >= 33
                            ? b.getParcelable("surface", SurfaceControl.class)
                            : (SurfaceControl) b.getParcelable("surface"));
            if (surface == null) throw new IOException("输出图层未就绪");
            try (SurfaceControl.Transaction transaction = new SurfaceControl.Transaction()) {
                SurfaceControl.Transaction.class
                        .getMethod("setSkipScreenshot", SurfaceControl.class, boolean.class)
                        .invoke(transaction, surface, true);
                transaction.apply();
            } finally {
                surface.release();
            }
            FrameSampler.resetOutput();
            original = new JSONObject().put("package", pkg).put("ownsSourceCap", false);
            outputs.put(kind, SystemClock.elapsedRealtime() + 7000);
            return new JSONObject().put("session", b.getLong("session"));

        } catch (Exception e) {
            release(kind);
            throw e;
        } finally {
            iam.getMethod("removeContentProviderExternal", String.class, IBinder.class)
                    .invoke(am, AUTH, token);
        }
    }

    static synchronized void heartbeat(String kind) throws IOException {
        if (original == null || !outputs.containsKey(kind)) throw new IOException("补帧会话已释放，请重新开启");
        outputs.put(kind, SystemClock.elapsedRealtime() + 7000);
    }

    static synchronized void release(String kind) throws Exception {
        outputs.remove(kind);
        if (outputs.isEmpty()) restore();
    }

    static synchronized void restore() throws Exception {
        outputs.clear();
        if (original == null && journal.exists())
            original =
                    new JSONObject(
                            new String(
                                    Files.readAllBytes(journal.toPath()),
                                    java.nio.charset.StandardCharsets.UTF_8));
        if (original == null) return;
        String pkg = original.getString("package");
        if (original.optBoolean("ownsSourceCap", true)) {
            ShellBridge.command("cmd", "game", "set", "--fps", original.getString("fps"), pkg);
            ShellBridge.command("cmd", "game", "mode", original.getString("mode"), pkg);
        }
        original = null;
        journal.delete();
        error = "";
    }

    static void start() {
        try {
            restore();
        } catch (Exception e) {
            error = e.toString();
        }
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
                .scheduleWithFixedDelay(
                        () -> {
                            synchronized (GenerationBridge.class) {
                                outputs.values().removeIf(v -> v < SystemClock.elapsedRealtime());
                                if (original != null
                                        && (outputs.isEmpty()
                                                || !ShellBridge.context
                                                        .getSystemService(PowerManager.class)
                                                        .isInteractive()))
                                    try {
                                        restore();
                                    } catch (Exception e) {
                                        error = e.toString();
                                    }
                            }
                        },
                        1,
                        1,
                        java.util.concurrent.TimeUnit.SECONDS);
    }
}
