package studio.handheld.sidebar;

import ai.onnxruntime.*;
import android.content.Context;
import android.system.Os;
import android.util.Log;
import java.io.*;
import java.nio.*;
import java.util.*;

/**
 * All motion estimation nodes and (in NPU mode) all midpoint synthesis nodes must be assigned to
 * QNN HTP. No CPU fallback, no model loading from plugins.
 */
public final class HtpInterpolator implements InterpolationAdapter.Engine {
    public static final int W = 960, H = 540, K = 4;
    public final boolean hybrid;
    private final ByteBuffer both = buffer(8);

    private ByteBuffer half(int index) {
        int len = both.capacity() / 2;
        ByteBuffer view = both.duplicate();
        view.position(index * len);
        view.limit((index + 1) * len);
        return view.slice().order(ByteOrder.nativeOrder());
    }

    @Override
    public ByteBuffer pair() {
        return both;
    }

    public final ByteBuffer[] images = {half(0), half(1)};
    public final ByteBuffer result;
    private final OnnxTensor[] tensors = new OnnxTensor[3];
    private final Map<String, OnnxTensor> input = new HashMap<>(), output = new HashMap<>();
    private OrtSession session;

    private static ByteBuffer buffer(int c) {
        return ByteBuffer.allocateDirect(W * H * c).order(ByteOrder.nativeOrder());
    }

    public HtpInterpolator(Context c, boolean hybrid) throws Exception {
        this.hybrid = hybrid;
        File pack = EngineLoader.pack(c, studio.handheld.sidebar.plugins.EnginePacks.VISUAL);
        String dir = new File(pack, "lib").getAbsolutePath();
        Os.setenv("ADSP_LIBRARY_PATH", dir + ";/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/dsp", true);
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        int channels = hybrid ? K : 8;
        result = buffer(channels);
        String asset = hybrid ? "motion" : "midpoint";
        try (OrtSession.SessionOptions opt = new OrtSession.SessionOptions();
                InputStream stream =
                        new FileInputStream(new File(pack, "interpolation/" + asset + ".onnx"));
                ByteArrayOutputStream model = new ByteArrayOutputStream()) {
            byte[] block = new byte[8192];
            for (int n; (n = stream.read(block)) > 0; ) model.write(block, 0, n);
            opt.addConfigEntry("session.disable_cpu_ep_fallback", "1");
            opt.setIntraOpNumThreads(1);
            Map<String, String> options = new HashMap<>();
            options.put("backend_path", dir + "/libQnnHtp.so");
            options.put("htp_performance_mode", "burst");
            options.put("offload_graph_io_quantization", "0");
            opt.addQnn(options);
            session = env.createSession(model.toByteArray(), opt);
            for (int i = 0; i < 3; i++)
                tensors[i] =
                        OnnxTensor.createTensor(
                                env,
                                i < 2 ? images[i] : result,
                                new long[] {1, H, W, i < 2 ? 4 : channels},
                                OnnxJavaType.UINT8);
            output.put("out", tensors[2]);
            run(1);
            Log.i("OdinHTP", asset + " QNN HTP only · " + env.getVersion());
        } catch (Throwable t) {
            close();
            throw t;
        }
    }

    public ByteBuffer image(int index) {
        return images[index];
    }

    public ByteBuffer result() {
        return result;
    }

    public double run(int current) throws OrtException {
        input.put("a", tensors[1 - current]);
        input.put("b", tensors[current]);
        long t = System.nanoTime();
        try (OrtSession.Result ignored = session.run(input, output)) {
            return (System.nanoTime() - t) * 1e-6;
        }
    }

    public void close() {
        for (OnnxTensor t : tensors) if (t != null) t.close();
        if (session != null)
            try {
                session.close();
            } catch (OrtException e) {
                Log.w("OdinHTP", "close", e);
            }
    }
}
