package studio.handheld.sidebar;

import android.content.*;
import android.os.*;
import android.app.*;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.graphics.drawable.*;

public class HudOverlay {
    final SidebarService service;
    TextView view;
    Handler handler = new Handler();
    boolean running;
    long total, idle;
    int generation;
    String cpu = "—", gpu = "—", temp = "—", frameMs = "—";
    double gameFps = Double.NaN, outputFps = Double.NaN;
    long outputSession = -1, outputRevision = -1;
    int outputRatio;

    public HudOverlay(SidebarService s) {
        service = s;
    }

    int dp(int n) {
        return Math.round(n * service.getResources().getDisplayMetrics().density);
    }

    void refresh() {
        stop();
        String app = service.foreground;
        android.content.SharedPreferences p = service.getSharedPreferences("profiles", 0);
        String prefix = p.getBoolean(app + ".independent", false) ? app : "global";
        String mode = p.getString(prefix + ".hud", "关闭");
        if (mode.equals("关闭")) return;
        view = new TextView(service);
        view.setTextColor(0xffeff5fa);
        view.setTextSize(11);
        if (!mode.startsWith("详细") && !mode.startsWith("诊断")) view.setSingleLine(true);
        view.setPadding(dp(12), dp(7), dp(12), dp(7));
        GradientDrawable b = new GradientDrawable();
        b.setColor(0x80172c3c);
        b.setCornerRadius(dp(mode.startsWith("详细") ? 10 : 30));
        view.setBackground(b);
        WindowManager.LayoutParams lp =
                new WindowManager.LayoutParams(
                        -2,
                        -2,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        service.getSystemService(WindowManager.class).addView(view, lp);
        running = true;
        tick(mode, generation);
    }

    void stop() {
        generation++;
        running = false;
        handler.removeCallbacksAndMessages(null);
        total = idle = 0;
        cpu = gpu = temp = frameMs = "—";
        gameFps = outputFps = Double.NaN;
        outputSession = outputRevision = -1;
        outputRatio = 0;
        if (view != null) {
            try {
                service.getSystemService(WindowManager.class).removeView(view);
            } catch (IllegalArgumentException ignored) {
            }
            view = null;
        }
    }

    void tick(String mode, int epoch) {
        if (!running || epoch != generation) return;
        if (!service.interactive()) {
            stop();
            return;
        }
        render(mode);
        DeviceAdapter.create(service)
                .execute(
                        DeviceTasks.command("metrics"),
                        result -> {
                            if (!running || epoch != generation) return;
                            if (result.optBoolean("ok")) {
                                try {
                                    String[] v = result.optString("cpu").trim().split("\\s+");
                                    long sum = 0;
                                    for (int i = 1; i < Math.min(v.length, 9); i++)
                                        sum += Long.parseLong(v[i]);
                                    long free =
                                            Long.parseLong(v[4])
                                                    + (v.length > 5 ? Long.parseLong(v[5]) : 0);
                                    cpu =
                                            total > 0 && sum > total
                                                    ? Math.round(
                                                                    Math.max(
                                                                            0,
                                                                            Math.min(
                                                                                    100,
                                                                                    100f
                                                                                            * (1
                                                                                                    - (free
                                                                                                                    - idle)
                                                                                                            / (float)
                                                                                                                    (sum
                                                                                                                            - total)))))
                                                            + "%"
                                                    : "—";
                                    total = sum;
                                    idle = free;
                                } catch (Exception e) {
                                    cpu = "—";
                                }
                                try {
                                    String[] v = result.optString("gpu").trim().split("\\s+");
                                    long busy = Long.parseLong(v[0]), all = Long.parseLong(v[1]);
                                    gpu =
                                            all > 0
                                                    ? Math.round(
                                                                    Math.max(
                                                                            0,
                                                                            Math.min(
                                                                                    100,
                                                                                    busy * 100f
                                                                                            / all)))
                                                            + "%"
                                                    : "—";
                                } catch (Exception e) {
                                    gpu = "—";
                                }
                                try {
                                    float t = Float.parseFloat(result.optString("chipTemp")) / 1000;
                                    temp = t >= 0 && t < 150 ? Math.round(t) + "°C" : "—";
                                } catch (Exception e) {
                                    temp = "—";
                                }
                            } else cpu = gpu = temp = "—";
                            render(mode);
                            sampleFrames(mode, epoch);
                        });
    }

    void sampleFrames(String mode, int epoch) {
        final String app = service.foreground;
        try {
            DeviceAdapter.create(service)
                    .execute(
                            DeviceTasks.command("frames").put("package", app),
                            r -> {
                                if (!running || epoch != generation) return;
                                gameFps =
                                        r.optBoolean("ok") && r.optBoolean("available")
                                                ? r.optDouble("fps", Double.NaN)
                                                : Double.NaN;
                                frameMs =
                                        r.optBoolean("ok")
                                                        && r.optBoolean("available")
                                                        && r.optDouble("frameMs", 0) > 0
                                                ? String.format(
                                                        java.util.Locale.ROOT,
                                                        "%.1f",
                                                        r.optDouble("frameMs"))
                                                : "—";
                                if (FrameGeneration.running) {
                                    final long session = FrameGeneration.session,
                                            revision = FrameGeneration.rateRevision;
                                    final int ratio = FrameGeneration.multiplier;
                                    try {
                                        DeviceAdapter.create(service)
                                                .execute(
                                                        DeviceTasks.command("frames")
                                                                .put("package", app)
                                                                .put("output", true),
                                                        out -> {
                                                            if (!running || epoch != generation)
                                                                return;
                                                            boolean current =
                                                                    FrameGeneration.running
                                                                            && !FrameGeneration
                                                                                    .paused
                                                                            && session
                                                                                    == FrameGeneration
                                                                                            .session
                                                                            && revision
                                                                                    == FrameGeneration
                                                                                            .rateRevision
                                                                            && ratio
                                                                                    == FrameGeneration
                                                                                            .multiplier
                                                                            && app.equals(
                                                                                    service.foreground)
                                                                            && SystemClock
                                                                                                    .elapsedRealtime()
                                                                                            - FrameGeneration
                                                                                                    .rateChangedAt
                                                                                    >= 1200;
                                                            outputFps =
                                                                    current
                                                                                    && out
                                                                                            .optBoolean(
                                                                                                    "ok")
                                                                                    && out
                                                                                            .optBoolean(
                                                                                                    "available")
                                                                            ? out.optDouble(
                                                                                    "fps",
                                                                                    Double.NaN)
                                                                            : Double.NaN;
                                                            outputSession = session;
                                                            outputRevision = revision;
                                                            outputRatio = ratio;
                                                            render(mode);
                                                            handler.postDelayed(
                                                                    () -> tick(mode, epoch), 800);
                                                        });
                                    } catch (Exception e) {
                                        outputFps = Double.NaN;
                                        handler.postDelayed(() -> tick(mode, epoch), 1000);
                                    }
                                } else {
                                    outputFps = Double.NaN;
                                    render(mode);
                                    handler.postDelayed(() -> tick(mode, epoch), 800);
                                }
                            });
        } catch (Exception e) {
            gameFps = outputFps = Double.NaN;
            handler.postDelayed(() -> tick(mode, epoch), 1000);
        }
    }

    void render(String mode) {
        if (view == null) return;
        boolean generated = FrameGeneration.running;
        boolean current =
                generated
                        && !FrameGeneration.paused
                        && outputSession == FrameGeneration.session
                        && outputRevision == FrameGeneration.rateRevision
                        && outputRatio == FrameGeneration.multiplier;
        String text =
                HudFrameRate.format(
                        generated && !current ? Double.NaN : gameFps,
                        current ? outputFps : Double.NaN,
                        generated);
        view.setContentDescription(generated ? "游戏原生帧率和实际输出帧率。" + text : "游戏实际呈现帧率。" + text);
        if (!mode.startsWith("极简")) {
            boolean detail = mode.startsWith("详细") || mode.startsWith("诊断");
            String sep = detail ? "\n" : "   |   ";
            text +=
                    sep
                            + "CPU "
                            + cpu
                            + sep
                            + "GPU "
                            + gpu
                            + sep
                            + temp
                            + sep
                            + "补帧 "
                            + (FrameGeneration.running && FrameGeneration.processingMs >= 0
                                    ? String.format(
                                            java.util.Locale.ROOT,
                                            "%.1f",
                                            FrameGeneration.processingMs)
                                    : "—")
                            + " ms";
            if (detail) {
                Intent battery =
                        service.registerReceiver(
                                null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
                service.getSystemService(ActivityManager.class).getMemoryInfo(memory);
                text +=
                        "\n"
                                + (generated
                                        ? "输出间隔 "
                                                + (current
                                                                && HudFrameRate.valid(outputFps)
                                                                && outputFps > 0
                                                        ? String.format(
                                                                java.util.Locale.ROOT,
                                                                "%.1f",
                                                                1000 / outputFps)
                                                        : "—")
                                        : "帧时间 " + frameMs)
                                + " ms\n"
                                + String.format(
                                        java.util.Locale.ROOT,
                                        "内存 %.1f / %.1f GB",
                                        (memory.totalMem - memory.availMem) / 1e9,
                                        memory.totalMem / 1e9)
                                + "\n电量 "
                                + (battery == null
                                        ? "—"
                                        : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) + "%");
            }
        }
        view.setText(text);
        WindowManager.LayoutParams size = (WindowManager.LayoutParams) view.getLayoutParams();
        if (size != null) {
            float widest = 0;
            for (String line : text.split("\n"))
                widest = Math.max(widest, view.getPaint().measureText(line));
            size.width =
                    Math.min(
                            service.getResources().getDisplayMetrics().widthPixels - dp(28),
                            (int) Math.ceil(widest)
                                    + view.getPaddingLeft()
                                    + view.getPaddingRight()
                                    + dp(2));
            size.height =
                    mode.startsWith("详细") || mode.startsWith("诊断")
                            ? view.getLineHeight() * 8
                                    + view.getPaddingTop()
                                    + view.getPaddingBottom()
                            : dp(30);
            service.getSystemService(WindowManager.class).updateViewLayout(view, size);
        }
    }

    private MetricsView busView;
    private Runnable busVisibilityListener;

    public void setBusVisibilityListener(Runnable listener) {
        busVisibilityListener = listener;
    }

    private void notifyBusVisibility() {
        handler.post(
                () -> {
                    if (busVisibilityListener != null) busVisibilityListener.run();
                });
    }

    public void stopBus() {
        if (busView != null) {
            try {
                service.getSystemService(WindowManager.class).removeViewImmediate(busView);
            } catch (Exception ignored) {
            }
            busView = null;
            notifyBusVisibility();
        }
    }

    public boolean busVisible() {
        return busView != null && busView.isAttachedToWindow();
    }

    public void showBus(org.json.JSONObject config, String[] values, org.json.JSONArray trace) {
        org.json.JSONArray metrics = config.optJSONArray("metrics");
        if (metrics == null || metrics.length() == 0) {
            stopBus();
            return;
        }
        WindowManager wm = service.getSystemService(WindowManager.class);
        boolean attaching = busView == null;
        if (attaching) busView = new MetricsView();
        WindowManager.LayoutParams lp =
                attaching
                        ? new WindowManager.LayoutParams(
                                1,
                                1,
                                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                                PixelFormat.TRANSLUCENT)
                        : (WindowManager.LayoutParams) busView.getLayoutParams();
        if (attaching) {
            lp.setTitle("OdinBusHud");
            lp.setFitInsetsTypes(0);
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
        int w = lp.width, h = lp.height, gravity = lp.gravity;
        String position = config.optString("position");
        boolean center = position.equals("顶部") || position.equals("底部");
        lp.gravity =
                (position.startsWith("底") || position.endsWith("下") ? Gravity.BOTTOM : Gravity.TOP)
                        | (center
                                ? Gravity.CENTER_HORIZONTAL
                                : position.startsWith("右") ? Gravity.RIGHT : Gravity.LEFT);
        lp.x = lp.y = 0;
        busView.update(
                config, metrics, values, trace, wm.getCurrentWindowMetrics().getBounds(), lp);
        if (attaching) wm.addView(busView, lp);
        else if (w != lp.width || h != lp.height || gravity != lp.gravity)
            wm.updateViewLayout(busView, lp);
        busView.invalidate();
    }

    private static final String[] LABELS = {
        "FPS", "帧时", "CPU", "CPU频率", "GPU", "GPU频率", "芯片 T", "功耗", "风扇", "内存", "电量", "网络", "补帧延迟",
        "NPU推理"
    };

    private static final int[] READING_COLORS = {
        0xff75efe2, 0xff75efe2, 0xff9bd2ff, 0xff9bd2ff, 0xffcaaaff, 0xffcaaaff, 0xffffa384,
        0xffffd080, 0xff8de6ff, 0xffb8cdfc, 0xff92edb8, 0xffc3def7, 0xffffd080, 0xff9deacb
    };

    public static int readingColor(int index, boolean colorful) {
        return colorful && index >= 0 && index < READING_COLORS.length
                ? READING_COLORS[index] : Color.WHITE;
    }

    private final class MetricsView extends View {
        private final int[] tints = new int[LABELS.length];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final String[] labels = new String[LABELS.length],
                readings = new String[LABELS.length];
        private final float[] x = new float[LABELS.length],
                y = new float[LABELS.length],
                offsets = new float[LABELS.length];
        private final Path graph = new Path();
        private int count, alpha;
        private float unit;

        MetricsView() {
            super(service);
            setContentDescription("实时性能监控");
            paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            paint.setFontFeatureSettings("tnum");
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            notifyBusVisibility();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            notifyBusVisibility();
        }

        void update(
                org.json.JSONObject config,
                org.json.JSONArray metrics,
                String[] values,
                org.json.JSONArray trace,
                Rect bounds,
                WindowManager.LayoutParams lp) {
            unit = Math.min(bounds.width() / 1280f, bounds.height() / 720f);
            alpha = Math.round(config.optInt("opacity", 75) * 2.55f);
            boolean colorful = "彩色".equals(config.optString("color", "彩色"));
            boolean vertical = config.optString("layout").equals("纵向块");
            boolean showTrace = false;
            String scale = config.optString("scale");
            paint.setTextSize((scale.equals("小") ? 12 : scale.equals("大") ? 24 : 16) * unit);
            count = metrics.length();
            float total = 0;
            for (int i = 0; i < count; i++) {
                int key = metrics.optInt(i);
                showTrace |= key == 1;
                tints[i] = readingColor(key, colorful);
                readings[i] = values[key];
                labels[i] = key == 0 && !values[key].equals("—") ? "" : LABELS[key] + " ";
                offsets[i] = paint.measureText(labels[i]);
                total += offsets[i] + paint.measureText(readings[i]);
            }
            // Only glyph padding is inside the window. There is no title row or screen inset.
            float pad = 4 * unit, top = 0, limit = bounds.width() - 2 * pad;
            float minGap = 7 * unit;
            if (!vertical && total + minGap * (count - 1) > limit) {
                // Keep the 13-item landscape strip on one line without shrinking portrait text to
                // illegibility.
                float fit = Math.max(.85f, (limit - minGap * (count - 1) - 2) / total);
                paint.setTextSize(paint.getTextSize() * fit);
                total = 0;
                for (int i = 0; i < count; i++) {
                    offsets[i] = paint.measureText(labels[i]);
                    total += offsets[i] + paint.measureText(readings[i]);
                }
            }
            float gap =
                    Math.max(
                            minGap,
                            Math.min(15 * unit, (limit - total - 1) / Math.max(1, count - 1)));
            Paint.FontMetrics font = paint.getFontMetrics();
            float step =
                    Math.max(font.descent - font.ascent, paint.getTextSize() * 1.24f) + 2 * unit;
            float width = 0, cursor = 0, baseline = top - font.ascent;
            for (int i = 0; i < count; i++) {
                float w = offsets[i] + paint.measureText(readings[i]);
                if (i > 0 && (vertical || cursor + w > limit)) {
                    cursor = 0;
                    baseline += step;
                }
                x[i] = pad + cursor;
                y[i] = baseline;
                width = Math.max(width, cursor + w);
                cursor += w + gap;
            }
            lp.width = Math.min(bounds.width(), (int) Math.ceil(width + 2 * pad));
            float bottom = baseline + font.descent;
            graph.rewind();
            if (showTrace) {
                float chartTop = bottom + 4 * unit, height = 20 * unit;
                int n = trace == null ? 0 : Math.min(90, trace.length());
                for (int i = 0; i < n && n > 1; i++) {
                    float ms = (float) trace.optDouble(trace.length() - n + i, 0);
                    float px = pad + width * i / (n - 1);
                    float py = chartTop + (1 - Math.max(0, Math.min(50, ms)) / 50) * height;
                    if (i == 0) graph.moveTo(px, py);
                    else graph.lineTo(px, py);
                }
                bottom = chartTop + height;
            }
            lp.height = (int) Math.ceil(bottom + top);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (alpha > 0) {
                paint.setColor(Color.argb(alpha, 7, 12, 19));
                canvas.drawRoundRect(0, 0, getWidth(), getHeight(), 4 * unit, 4 * unit, paint);
            }
            paint.setShadowLayer(1.8f * unit, 0, .5f * unit, 0xff000000);
            for (int i = 0; i < count; i++) {
                paint.setColor(Color.WHITE);
                canvas.drawText(labels[i], x[i], y[i], paint);
                paint.setColor(tints[i]);
                canvas.drawText(readings[i], x[i] + offsets[i], y[i], paint);
            }
            paint.clearShadowLayer();
            if (!graph.isEmpty()) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(0x99000000);
                paint.setStrokeWidth(2.5f * unit);
                canvas.drawPath(graph, paint);
                paint.setColor(0xff80dcf9);
                paint.setStrokeWidth(1.25f * unit);
                canvas.drawPath(graph, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }
    }
}
