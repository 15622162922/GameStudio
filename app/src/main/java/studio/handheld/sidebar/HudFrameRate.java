package studio.handheld.sidebar;

/**
 * Both readings come from actual presentation timestamps. The configured multiplier is not a
 * measurement.
 */
public final class HudFrameRate {
    private HudFrameRate() {}

    static boolean valid(double fps) {
        return Double.isFinite(fps) && fps >= 0;
    }

    private static String reading(double fps) {
        return valid(fps) ? Long.toString(Math.round(fps)) : "—";
    }

    public static String format(double source, double output, boolean generated) {
        return reading(source) + (generated ? " → " + reading(output) : "") + " FPS";
    }
}
