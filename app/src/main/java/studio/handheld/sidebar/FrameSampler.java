package studio.handheld.sidebar;

import java.util.*;
import java.util.regex.*;
import org.json.*;

/** SurfaceFlinger actual-present timestamps, never the configured frame-rate. */
final class FrameSampler {
    static final Map<String, String> layers = new HashMap<>();
    static final Map<String, Long> scans = new HashMap<>();

    static synchronized void resetOutput() {
        layers.remove("output");
        scans.remove("output");
    }

    static synchronized JSONObject sample(String target, boolean output, boolean timing)
            throws Exception {
        if (!target.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+"))
            throw new IllegalArgumentException("包名不合法");
        String key = output ? "output" : target;
        long now = System.nanoTime();
        String layer = layers.get(key);
        JSONObject result = null;
        if (layer != null) result = measure(layer, now, output && timing);
        if (layer == null || now - scans.getOrDefault(key, 0L) > 5000000000L) {
            String list = ShellBridge.command("dumpsys", "SurfaceFlinger", "--list");
            ArrayList<String> candidates = new ArrayList<>();
            for (String line : list.split("\\n")) {
                String n = line.trim();
                if (n.startsWith("RequestedLayerState{"))
                    n =
                            n.substring(20)
                                    .split(" parentId=| z=| relativeParentId=", 2)[0]
                                    .replaceAll("\\}$", "");
                if (!(output
                        ? n.contains("SurfaceView[Sidebar Frame Output](BLAST)")
                        : n.contains(target + "/"))) continue;
                if (n.contains("ActivityRecord")
                        || n.contains("animation-leash")
                        || n.contains("Surface(name=")) continue;
                candidates.add(n);
            }
            candidates.sort((a, b) -> Integer.compare(id(b), id(a)));
            long newest = 0;
            for (String n : candidates.subList(0, Math.min(6, candidates.size()))) {
                JSONObject r = measure(n, now, output && timing);
                long last = r.optLong("last");
                if (last > newest) {
                    newest = last;
                    layer = n;
                    result = r;
                }
            }
            if (layer != null) layers.put(key, layer);
            scans.put(key, now);
        }
        return result == null ? new JSONObject().put("available", false) : result;
    }

    static int id(String n) {
        try {
            return Integer.parseInt(n.substring(n.lastIndexOf('#') + 1));
        } catch (Exception e) {
            return 0;
        }
    }

    static JSONObject measure(String layer, long now, boolean timing) throws Exception {
        TreeSet<Long> times = new TreeSet<>();
        String dump = ShellBridge.command("dumpsys", "SurfaceFlinger", "--latency", layer);
        // Reuse the existing output FPS read. Column 1 is EGL's desired timestamp,
        // column 2 the actual present. No buffer is counted merely because it was posted.
        JSONArray pairs = timing ? new JSONArray() : null;
        for (String line : dump.split("\\n")) {
            String[] cells = line.trim().split("\\s+");
            if (cells.length != 3) continue;
            try {
                long t = Long.parseLong(cells[1]);
                if (t <= 0 || t == Long.MAX_VALUE || t > now + 100000000L || !times.add(t))
                    continue;
                if (timing && t >= now - 1000000000L) {
                    long desired = Long.parseLong(cells[0]);
                    if (desired > 0 && desired <= t) pairs.put(desired).put(t);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        JSONObject r = new JSONObject().put("layer", layer).put("available", !times.isEmpty());
        if (timing) r.put("presentPairsNs", pairs);
        if (times.isEmpty()) return r;
        long last = times.last();
        r.put("last", last);
        if (now - last > 2000000000L) return r.put("fps", 0).put("frameMs", 0);
        long start = Math.max(times.first(), last - 1000000000L);
        SortedSet<Long> recent = times.tailSet(start);
        if (recent.size() < 2) return r.put("available", false);
        JSONArray intervals = new JSONArray();
        Long before = null;
        for (Long t : recent) {
            if (before != null) intervals.put((t - before) / 1e6);
            before = t;
        }
        r.put("intervalsMs", intervals);
        double span = (recent.last() - recent.first()) / 1e9;
        return r.put("fps", (recent.size() - 1) / span)
                .put("frameMs", span * 1000 / (recent.size() - 1));
    }
}
