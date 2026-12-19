package studio.handheld.sidebar;

/** A manual input controls only the shared capture surface; it never requests game downscaling. */
final class UpscaleInput {
    final int width, height;
    final String effectiveMode;

    UpscaleInput(
            int outputWidth,
            int outputHeight,
            String mode,
            int manualShortSide,
            double measured,
            double requested) {
        if (outputWidth < 2 || outputHeight < 2) throw new IllegalArgumentException("无效屏幕尺寸");
        boolean manual = "manual".equals(mode);
        boolean system = "system".equals(mode);
        if (!manual && !system && !"auto".equals(mode))
            throw new IllegalArgumentException("无效采集模式");
        if (manual && manualShortSide != 540 && manualShortSide != 720 && manualShortSide != 900)
            throw new IllegalArgumentException("无效采集尺寸");
        double actual = measured > 0 && measured <= 1 ? measured : 1;
        double ratio =
                manual
                        ? Math.min(
                                1, (double) manualShortSide / Math.min(outputWidth, outputHeight))
                        : actual;
        width = Math.max(2, (int) Math.round(outputWidth * ratio));
        height = Math.max(2, (int) Math.round(outputHeight * ratio));
        if (system && Math.abs(actual - requested) > .015)
            effectiveMode = "downscalePendingRestart";
        else if (width == outputWidth && height == outputHeight) effectiveMode = "sameResRcas";
        else effectiveMode = manual ? "manualCapture" : "spatialReconstruction";
    }
}
