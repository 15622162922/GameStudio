package studio.handheld.sidebar;

import android.app.*;
import android.content.*;
import android.os.*;
import android.media.projection.*;

/** Consent never launches, restarts or force-stops the source application. */
public final class UpscaleConsentActivity extends OverlayConsentActivity {
    private int epoch;

    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        epoch = getIntent().getIntExtra("epoch", -1);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        if (saved != null || !current()) {
            cancel("采集授权已取消，请重试");
            return;
        }
        try {
            requestProjection(52);
        } catch (Exception e) {
            cancel(e.toString());
        }
    }

    private boolean current() {
        return epoch == UpscaleSession.epoch && UpscaleSession.enabled;
    }

    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 52) return;
        if (result != RESULT_OK
                || data == null
                || !current()
                || SidebarService.instance == null
                || !SidebarService.instance.interactive()) {
            cancel("已取消采集");
            return;
        }
        try {
            UpscaleSession.consent = "granted";
            UpscaleSession.phase = "starting";
            startForegroundService(
                    new Intent(this, UpscaleService.class)
                            .putExtra("epoch", epoch)
                            .putExtra("result", result)
                            .putExtra("data", data));
            finish();
        } catch (Exception e) {
            cancel(e.toString());
        }
    }

    private void cancel(String why) {
        if (current()) {
            UpscaleSession.stop(this);
            UpscaleSession.status = why;
            UpscaleSession.consent = "denied";
            UpscaleSession.changed();
        }
        finish();
    }
}
