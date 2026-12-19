package local.odin.keyprobe;

/** JNI ABI only; binaries recovered from the user's original test APK. */
public final class GlobalService {
    static {
        System.loadLibrary("frameprobe");
    }

    public static native String startLiveNative(android.view.Surface surface, String outputLog);

    public static native String liveFrameNative(
            android.hardware.HardwareBuffer buffer,
            int multiplier,
            boolean reset,
            long imageTime,
            long arrival,
            long fenceReady,
            long frameId,
            int backend);

    public static native String liveStatsNative();

    public static native void stopLiveNative();
}
