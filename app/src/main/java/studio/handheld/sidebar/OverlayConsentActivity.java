package studio.handheld.sidebar;

import android.app.Activity;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/** Temporarily yield input and visual coverage to the system, without tearing down the sidebar. */
abstract class OverlayConsentActivity extends Activity {
    private Runnable restore;

    final void requestProjection(int request) {
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        SidebarService sidebar = SidebarService.instance;
        if (sidebar != null && sidebar.consoleHost != null)
            restore = sidebar.consoleHost.yieldForCaptureConsent();
        startActivityForResult(
                Build.VERSION.SDK_INT >= 34
                        ? manager.createScreenCaptureIntent(
                                MediaProjectionConfig.createConfigForDefaultDisplay())
                        : manager.createScreenCaptureIntent(),
                request);
    }

    private void releaseSidebar() {
        Runnable callback = restore;
        restore = null;
        if (callback != null) new Handler(Looper.getMainLooper()).post(callback);
    }

    @Override
    public void finish() {
        super.finish();
        releaseSidebar();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releaseSidebar();
    }
}
