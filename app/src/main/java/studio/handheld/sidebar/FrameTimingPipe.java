package studio.handheld.sidebar;

import android.os.ParcelFileDescriptor;
import android.system.Os;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * Drain the existing native TSV sink without per-frame writes to flash. The sink must stay next to
 * lsfg-shaders: native also uses its parent as the asset base.
 */
final class FrameTimingPipe implements Closeable {
    private ParcelFileDescriptor writer;
    private File path;

    String open(File dir, FrameLatency latency) throws Exception {
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        writer = pipe[1];
        try {
            path = new File(dir, "generation-timing-pipe.tsv");
            if (android.system.OsConstants.S_ISLNK(linkMode(path)) && !path.delete())
                throw new IOException("Stale timing pipe");
            Os.symlink("/proc/self/fd/" + writer.getFd(), path.getPath());
            // Probe that the native library can open this path before selecting it.
            try (FileOutputStream probe = new FileOutputStream(path)) {
                probe.flush();
            }
            Thread drain =
                    new Thread(
                            () -> {
                                try (BufferedReader reader =
                                        new BufferedReader(
                                                new InputStreamReader(
                                                        new ParcelFileDescriptor
                                                                .AutoCloseInputStream(pipe[0]),
                                                        StandardCharsets.US_ASCII))) {
                                    String line;
                                    while ((line = reader.readLine()) != null)
                                        latency.readPost(line);
                                } catch (IOException e) {
                                    Log.w("OdinLatency", "Timing stream closed", e);
                                }
                            },
                            "odin-frame-timestamps");
            drain.setDaemon(true);
            drain.start();
            return path.getPath();
        } catch (Exception e) {
            close();
            pipe[0].close();
            throw e;
        }
    }

    private static int linkMode(File file) {
        try {
            return Os.lstat(file.getPath()).st_mode;
        } catch (android.system.ErrnoException e) {
            return 0;
        }
    }

    @Override
    public void close() {
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException ignored) {
            }
            writer = null;
        }
        if (path != null) {
            if (android.system.OsConstants.S_ISLNK(linkMode(path)) && !path.delete())
                Log.w("OdinLatency", "Could not remove timing pipe");
            path = null;
        }
    }
}
