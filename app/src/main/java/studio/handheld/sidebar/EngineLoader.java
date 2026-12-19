package studio.handheld.sidebar;

import android.content.Context;
import android.hardware.HardwareBuffer;
import android.view.Surface;
import dalvik.system.PathClassLoader;
import java.io.File;
import studio.handheld.sidebar.plugins.EnginePacks;

/**
 * Java code is loaded only from the installed host APK. Give JNI adapters their own search path so
 * dependencies and dlopen resolve in the same namespace.
 */
public final class EngineLoader {
    private EngineLoader() {}

    private static ClassLoader fgLoader, npuLoader;
    private static Gpu gpu;

    public interface Gpu {
        String start(Surface output, String path);

        String frame(
                HardwareBuffer image,
                int multiplier,
                boolean reset,
                long time,
                long now,
                long ready,
                long number,
                int backend);

        void stop();
    }

    public static final class GpuEntry implements Gpu {
        public GpuEntry() {
            System.loadLibrary("lsfgprobe");
            System.loadLibrary("frameprobe");
        }

        public String start(Surface surface, String log) {
            return local.odin.keyprobe.GlobalService.startLiveNative(surface, log);
        }

        public String frame(
                HardwareBuffer b, int m, boolean r, long t, long a, long f, long n, int backend) {
            return local.odin.keyprobe.GlobalService.liveFrameNative(b, m, r, t, a, f, n, backend);
        }

        public void stop() {
            local.odin.keyprobe.GlobalService.stopLiveNative();
        }
    }

    private static ClassLoader create(Context ctx, File pack) {
        return new PathClassLoader(
                ctx.getApplicationInfo().sourceDir,
                new File(pack, "lib").getAbsolutePath(),
                EngineLoader.class.getClassLoader()) {
            @Override
            protected synchronized Class<?> loadClass(String name, boolean resolve)
                    throws ClassNotFoundException {
                if (name.equals(GpuEntry.class.getName())
                        || name.equals("local.odin.keyprobe.GlobalService")
                        || name.startsWith("ai.onnxruntime.")
                        || name.equals(HtpInterpolator.class.getName())) {
                    Class<?> loaded = findLoadedClass(name);
                    return loaded != null ? loaded : findClass(name);
                }
                return super.loadClass(name, resolve);
            }
        };
    }

    public static File pack(Context ctx, String id) {
        return EnginePacks.get(ctx).checkedDirectory(id);
    }

    public static synchronized Gpu gpu(Context c) throws Exception {
        File dir = pack(c, EnginePacks.VISUAL);
        if (gpu == null) {
            fgLoader = create(c, dir);
            gpu =
                    (Gpu)
                            Class.forName(GpuEntry.class.getName(), true, fgLoader)
                                    .getConstructor()
                                    .newInstance();
        }
        return gpu;
    }

    /** Compile the actual vendor passes off-screen. Never asks for a projection. */
    public static void checkGraphics(Context c) throws Exception {
        gpu(c);
        try (UpscaleRenderer renderer =
                new UpscaleRenderer(
                        c,
                        64,
                        64,
                        new android.os.Handler(android.os.Looper.getMainLooper()),
                        () -> {})) {
            renderer.prepareUpscale(c);
        }
    }

    static synchronized InterpolationAdapter.Engine npu(Context c, boolean hybrid)
            throws Exception {
        File dir = pack(c, EnginePacks.VISUAL);
        // The vendor library grant belongs to the host APK's class loader.
        System.loadLibrary("cdsprpc");
        if (npuLoader == null) npuLoader = create(c, dir);
        return (InterpolationAdapter.Engine)
                Class.forName(HtpInterpolator.class.getName(), true, npuLoader)
                        .getConstructor(Context.class, boolean.class)
                        .newInstance(c, hybrid);
    }
}
