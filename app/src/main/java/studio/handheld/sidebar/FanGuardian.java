package studio.handheld.sidebar;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.SystemClock;
import android.util.AtomicFile;
import java.io.*;

/** Shell-only recovery process, independent of both UI and the primary bridge. */
public final class FanGuardian {
    static final String SOCKET = "studio.handheld.sidebar.fan.guardian.v1";
    static final AtomicFile HEARTBEAT =
            new AtomicFile(new File("/data/local/tmp/sidebar-fan-heartbeat.bin"));

    static void touch() throws IOException {
        FileOutputStream stream = HEARTBEAT.startWrite();
        try {
            DataOutputStream out = new DataOutputStream(stream);
            out.writeInt(android.os.Process.myPid());
            out.writeLong(SystemClock.elapsedRealtime());
            out.flush();
            HEARTBEAT.finishWrite(stream);
        } catch (IOException e) {
            HEARTBEAT.failWrite(stream);
            throw e;
        }
    }

    static boolean available() {
        try (LocalSocket socket = new LocalSocket()) {
            socket.connect(new LocalSocketAddress(SOCKET));
            socket.setSoTimeout(500);
            return socket.getPeerCredentials().getUid() == 2000
                    && new DataInputStream(socket.getInputStream()).readBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    public static void main(String[] args) throws Exception {
        if (android.os.Process.myUid() != 2000) throw new SecurityException("shell only");
        final LocalServerSocket server;
        try {
            server = new LocalServerSocket(SOCKET);
        } catch (IOException existing) {
            return;
        }
        Thread ping =
                new Thread(
                        () -> {
                            while (true) {
                                try (LocalSocket client = server.accept()) {
                                    if (client.getPeerCredentials().getUid() == 2000)
                                        new DataOutputStream(client.getOutputStream())
                                                .writeBoolean(true);
                                } catch (Exception ignored) {
                                }
                            }
                        },
                        "fan-guardian-ping");
        ping.setDaemon(true);
        ping.start();
        while (true) {
            try {
                UpscaleBridge.guardianCheck();
                if (FanController.journal.exists()) {
                    boolean restore = false;
                    try (DataInputStream in = new DataInputStream(HEARTBEAT.openRead())) {
                        int pid = in.readInt();
                        long stamp = in.readLong();
                        restore =
                                !new File("/proc/" + pid).exists()
                                        || SystemClock.elapsedRealtime() - stamp > 7000;
                    } catch (IOException missing) {
                        restore = true;
                    }
                    if (restore) {
                        FanController.restore();
                        System.out.println(
                                "Factory fan settings restored at "
                                        + SystemClock.elapsedRealtime());
                    }
                }
            } catch (Exception e) {
                System.err.println("Fan recovery pending: " + e);
            }
            Thread.sleep(1000);
        }
    }
}
