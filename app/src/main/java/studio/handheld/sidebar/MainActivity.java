package studio.handheld.sidebar;

import android.app.*;
import android.os.*;
import android.content.*;
import android.view.*;

public class MainActivity extends Activity {
    SidebarView content;

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        if (getIntent().getBooleanExtra("previewOverlay", false)
                && SidebarService.instance != null) {
            preview(getIntent());
            return;
        }
        if (!getIntent().getBooleanExtra("legacyUi", false)) {
            try {
                Class<?> entry = Class.forName("studio.handheld.sidebar.console.ConsoleActivity");
                Intent next =
                        new Intent(this, entry)
                                .addFlags(
                                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                if (getIntent().getExtras() != null) next.putExtras(getIntent().getExtras());
                next.putExtra(
                        "consoleLaunch",
                        !getIntent().hasExtra("page")
                                && !getIntent().getBooleanExtra("previewOverlay", false)
                                && !getIntent().getBooleanExtra("safeMode", false));
                startActivity(next);
                finish();
                return;
            } catch (ClassNotFoundException ignored) {
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(5894);
        show();
        preview(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        preview(i);
    }

    void preview(Intent i) {
        if (i.getBooleanExtra("previewOverlay", false) && SidebarService.instance != null) {
            finish();
            new Handler()
                    .postDelayed(
                            () -> {
                                if (SidebarService.instance != null)
                                    SidebarService.instance.toggle();
                            },
                            500);
        }
    }

    void show() {
        String app =
                SidebarService.instance == null
                        ? "com.droiddeck.launcher"
                        : SidebarService.instance.foreground;
        content = new SidebarView(this, app, false, () -> finish());
        setContentView(content);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (content != null
                && (e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)
            return content.dispatchGenericMotionEvent(e);
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (content != null) {
            int k = e.getKeyCode();
            if (k >= 19 && k <= 23
                    || k == 96
                    || k == 97
                    || k == 4
                    || k == 66
                    || k == 102
                    || k == 103) {
                if (e.getAction() == KeyEvent.ACTION_DOWN) content.control(k);
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }
}
