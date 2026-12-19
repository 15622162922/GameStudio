package studio.handheld.sidebar;

import java.util.Arrays;

/**
 * Timestamps only, all CLOCK_MONOTONIC. No capture pixels or disk log. A native output packet
 * starts with its older source image (index zero), followed by interpolated images. Only count
 * originals that reached display.
 */
final class FrameLatency {
    static final int CAPACITY = 256;
    static final long SECOND = 1_000_000_000L;
    private final long[] capture = new long[CAPACITY],
            postStart = new long[CAPACITY],
            postEnd = new long[CAPACITY],
            texture = new long[CAPACITY],
            requested = new long[CAPACITY];
    private int posts, sends;
    private long since;

    synchronized void reset(long now) {
        since = now;
        posts = sends = 0;
        Arrays.fill(capture, 0L);
        Arrays.fill(requested, 0L);
    }

    // Called by the timing reader, never on the frame-generation thread.
    void readPost(String line) {
        if (line.isEmpty() || line.charAt(0) < '0' || line.charAt(0) > '9') return;
        String[] f = line.split("\t", -1);
        if (f.length != 15 || !"0".equals(f[1]) || !"0".equals(f[13])) return;
        try {
            long first = Long.parseLong(f[3]), second = Long.parseLong(f[4]);
            long start = Long.parseLong(f[11]), end = Long.parseLong(f[12]);
            if (first <= 0
                    || first >= second
                    || second > start
                    || start > end
                    || end - first > SECOND) return;
            synchronized (this) {
                if (first < since) return;
                int i = posts++ & (CAPACITY - 1);
                capture[i] = first;
                postStart[i] = start;
                postEnd[i] = end;
            }
        } catch (NumberFormatException ignored) {
            /* incomplete diagnostic record */
        }
    }

    // Direct path knows exactly which captured original was swapped. Never
    // attribute the second swap (synthesized midpoint) to the next original.
    synchronized void direct(long originalNs, long desiredNs) {
        if (originalNs < since || originalNs <= 0 || originalNs > desiredNs) return;
        int i = posts++ & (CAPACITY - 1);
        capture[i] = originalNs;
        postStart[i] = postEnd[i] = desiredNs;
        submitted(desiredNs, desiredNs);
    }

    // One small, allocation-free record per final EGL swap.
    synchronized void submitted(long textureNs, long desiredNs) {
        if (textureNs < since || textureNs <= 0 || textureNs > desiredNs) return;
        int i = sends++ & (CAPACITY - 1);
        texture[i] = textureNs;
        requested[i] = desiredNs;
    }

    static final class Stats {
        final double medianMs, p95Ms;
        final int count;
        final long lastNs;

        Stats(long[] sorted, int n, long last) {
            count = n;
            lastNs = last;
            medianMs = (sorted[(n - 1) / 2] + sorted[n / 2]) / 2e6;
            p95Ms = sorted[(int) Math.ceil(n * .95) - 1] / 1e6;
        }
    }

    // Snapshot first so that matching/sorting cannot block the GL loop.
    Stats measure(long[] pairs, long now) {
        if (pairs == null || pairs.length < 6 || (pairs.length & 1) != 0) return null;
        long[] src, start, end, latched, sent;
        long cutoff;
        synchronized (this) {
            cutoff = Math.max(since, now - SECOND);
            src = capture.clone();
            start = postStart.clone();
            end = postEnd.clone();
            latched = texture.clone();
            sent = requested.clone();
        }
        long[] delays = new long[pairs.length / 2];
        int count = 0;
        long latest = 0;
        for (int n = 0; n < pairs.length; n += 2) {
            long desired = pairs[n], actual = pairs[n + 1];
            if (actual < cutoff || actual > now || desired <= 0 || actual < desired) continue;
            int swap = -1;
            for (int i = 0; i < CAPACITY; i++) {
                if (sent[i] != desired) continue;
                if (swap >= 0) {
                    swap = -1;
                    break;
                }
                swap = i;
            }
            if (swap < 0) continue;
            // A queued native buffer has an auto-timestamp inside unlockAndPost.
            // Never use a nearest neighbour: it might be a generated frame.
            int post = -1;
            for (int i = 0; i < CAPACITY; i++) {
                if (src[i] == 0 || latched[swap] < start[i] || latched[swap] > end[i]) continue;
                if (post >= 0) {
                    post = -1;
                    break;
                }
                post = i;
            }
            if (post < 0 || actual - src[post] > SECOND) continue;
            delays[count++] = actual - src[post];
            latest = Math.max(latest, actual);
            src[post] = 0;
        }
        if (count < 3 || now - latest > SECOND / 2) return null;
        Arrays.sort(delays, 0, count);
        return new Stats(delays, count, latest);
    }
}
