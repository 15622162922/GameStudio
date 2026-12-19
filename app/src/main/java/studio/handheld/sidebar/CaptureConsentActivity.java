package studio.handheld.sidebar;

import android.app.*;
import android.content.*;
import android.os.*;
import android.media.projection.*;

public final class CaptureConsentActivity extends OverlayConsentActivity {
    int epoch;

    public void onCreate(Bundle state) {
        super.onCreate(state);
        epoch = getIntent().getIntExtra("epoch", FrameGeneration.requestEpoch);
        if (state != null || epoch != FrameGeneration.requestEpoch || !FrameSession.enabled) {
            if (state != null) FrameSession.reject(epoch, "采集授权界面已重建，请重试");
            finish();
            return;
        }
        try {
            requestProjection(51);
        } catch (Exception e) {
            FrameSession.reject(epoch, e.toString());
            finish();
        }
    }

    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 51
                && result == RESULT_OK
                && data != null
                && epoch == FrameGeneration.requestEpoch
                && FrameSession.enabled
                && SidebarService.instance != null
                && SidebarService.instance.interactive()) {
            FrameSession.approve(epoch);
            Intent i =
                    new Intent(this, FrameGeneration.class)
                            .putExtra("epoch", epoch)
                            .putExtra("result", result)
                            .putExtra("data", data)
                            .putExtra("package", getIntent().getStringExtra("package"));
            try {
                startForegroundService(i);
            } catch (Exception e) {
                FrameSession.fail(this, "采集启动失败: " + e.getMessage());
            }
        } else FrameSession.reject(epoch, "已取消采集");
        finish();
    }
}
