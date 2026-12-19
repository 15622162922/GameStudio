package studio.handheld.sidebar;

import android.app.*;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** Small native handoff dialog using the console's 1280×720 design scale. */
final class UpscaleChoiceDialog {
    static void show(Activity activity, Runnable restart, Runnable current, Runnable cancel) {
        android.graphics.Rect bounds =
                activity.getWindowManager().getMaximumWindowMetrics().getBounds();
        float scale = Math.min(bounds.width() / 1280f, bounds.height() / 720f);
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * scale);
        root.setPadding(pad, pad, pad, pad);
        root.setBackground(surface(scale, 0xff0e1520, 0xff3b505f));
        TextView title = new TextView(activity);
        title.setText("应用超分质量档");
        title.setTextColor(0xffe9f3fa);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24 * scale);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);
        TextView body = new TextView(activity);
        body.setText("低分渲染需要重启应用，请先保存游戏进度。\n也可保持当前画面，仅做增强。");
        body.setTextColor(0xff9baebd);
        body.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16 * scale);
        body.setLineSpacing(5 * scale, 1);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = 16 * Math.round(scale);
        bp.bottomMargin = Math.round(24 * scale);
        root.addView(body, bp);
        LinearLayout row = new LinearLayout(activity);
        Button initial = null;
        String[] labels = {"重启并采集", "仅采集当前画面", "取消"};
        Runnable[] actions = {restart, current, cancel};
        for (int i = 0; i < 3; i++) {
            Button button = new Button(activity);
            button.setText(labels[i]);
            button.setAllCaps(false);
            button.setTextColor(0xffdeeff9);
            button.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15 * scale);
            button.setPadding(0, 0, 0, 0);
            StateListDrawable bg = new StateListDrawable();
            bg.addState(
                    new int[] {android.R.attr.state_pressed},
                    surface(scale, 0xff263d50, 0xff80dcf9));
            bg.addState(
                    new int[] {android.R.attr.state_focused},
                    surface(scale, 0xff203545, 0xff80dcf9));
            bg.addState(new int[] {}, surface(scale, 0xff121d29, 0xff354958));
            button.setBackground(bg);
            LinearLayout.LayoutParams b =
                    new LinearLayout.LayoutParams(0, Math.round(44 * scale), 1);
            if (i > 0) b.leftMargin = Math.round(10 * scale);
            row.addView(button, b);
            final Runnable action = actions[i];
            button.setOnClickListener(
                    v -> {
                        dialog.dismiss();
                        action.run();
                    });
            if (i == 1) initial = button;
        }
        root.addView(row);
        dialog.setContentView(root);
        dialog.setOnCancelListener(d -> cancel.run());
        dialog.setOnKeyListener(
                (d, key, e) -> {
                    if (e.getAction() != KeyEvent.ACTION_DOWN)
                        return key == KeyEvent.KEYCODE_BUTTON_A || key == KeyEvent.KEYCODE_BUTTON_B;
                    if (key == KeyEvent.KEYCODE_BUTTON_A) {
                        View focus = dialog.getCurrentFocus();
                        if (focus != null) focus.performClick();
                        return true;
                    }
                    if (key == KeyEvent.KEYCODE_BUTTON_B) {
                        dialog.cancel();
                        return true;
                    }
                    return false;
                });
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.45f);
        window.getDecorView().setSystemUiVisibility(5894);
        dialog.show();
        window.setLayout(Math.round(720 * scale), -2);
        initial.requestFocus();
    }

    private static GradientDrawable surface(float scale, int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(10 * scale);
        d.setStroke(Math.max(1, Math.round(scale)), stroke);
        return d;
    }
}
