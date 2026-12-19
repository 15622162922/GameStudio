package studio.handheld.sidebar;

import android.content.Context;
import android.os.Build;
import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * Platform integration boundary. No module loading, system property writes or shell calls. A
 * provider may return a different inference implementation with the same public tensor contract.
 * Frame input is RGBA8. Hybrid returns 4-channel UINT8 flow. NPU returns interleaved RGBA8 and four
 * luma residuals (zero=128).
 */
public interface InterpolationAdapter {
    enum Policy {
        NONE,
        SWITCH,
        AUTOMATIC
    }

    Policy policy();

    String name();

    default NpuPlatform platform() {
        return NpuPlatform.RUNTIME;
    }

    default boolean missingCdspNode() {
        return platform().read() == NpuPlatform.State.MISSING;
    }

    Engine open(Context app, boolean hybrid) throws Exception;

    interface Engine extends AutoCloseable {
        ByteBuffer image(int index);

        default ByteBuffer pair() {
            return null;
        }

        ByteBuffer result();

        double run(int current) throws Exception;

        void close();
    }

    static InterpolationAdapter qnn(boolean manual) {
        String soc = Build.SOC_MODEL.toUpperCase(Locale.ROOT);
        // This distribution contains only the V79 skeleton. A matching SoC is
        // necessary but NOT sufficient: require both graphs to execute first.
        boolean v79 = soc.equals("CQ8725S") || soc.startsWith("SM8750");
        return new InterpolationAdapter() {
            public Policy policy() {
                return !v79 ? Policy.NONE : manual ? Policy.SWITCH : Policy.AUTOMATIC;
            }

            public String name() {
                return v79 ? "Hexagon · HTP V79" : "未适配 NPU";
            }

            public NpuPlatform platform() {
                if (!v79) return NpuPlatform.UNSUPPORTED;
                return manual && soc.equals("CQ8725S")
                        ? NpuPlatform.ODIN_PORTAL
                        : NpuPlatform.RUNTIME;
            }

            public Engine open(Context app, boolean hybrid) throws Exception {
                if (!v79) throw new UnsupportedOperationException("未适配该处理器");
                return EngineLoader.npu(app, hybrid);
            }
        };
    }
}
