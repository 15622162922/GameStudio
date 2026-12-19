package studio.handheld.sidebar;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.media.projection.MediaProjectionConfig;
import android.os.*;

/** Keep a visible activity until the microphone FGS actually starts. */
public final class RecorderConsentActivity extends Activity {
    private int epoch;
    private boolean requested, started;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        epoch = getIntent().getIntExtra("epoch", -1);
        if (epoch != RecorderSession.epoch) {
            finish();
            return;
        }
        if (b != null) {
            RecorderSession.reject("授权界面已重建，请重试");
            finish();
            return;
        }
        // A plugin joining an enhancement-only session must not silently start saving
        // screen content. This is a local decision, not a second MediaProjection grant.
        String caller = getIntent().getStringExtra("confirmCaller");
        if (caller != null) {
            new android.app.AlertDialog.Builder(
                            this, android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle("允许插件录制屏幕？")
                    .setMessage(caller + " 请求把当前画面保存到 Movies/Odin")
                    .setPositiveButton("开始录制", (d, w) -> audioPermission())
                    .setNegativeButton("取消", (d, w) -> cancelRequest())
                    .setOnCancelListener(d -> cancelRequest())
                    .show();
        } else audioPermission();
    }

    private void cancelRequest() {
        if (epoch == RecorderSession.epoch) RecorderSession.reject("已取消录制");
        finish();
    }

    private void audioPermission() {
        if (epoch != RecorderSession.epoch) {
            finish();
            return;
        }
        if ((RecorderSession.systemAudio || RecorderSession.mic)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 41);
        else capture();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 41) {
            if (grants.length == 0 || grants[0] != PackageManager.PERMISSION_GRANTED)
                RecorderSession.audioNote = "无录音权限 · 仅录画面";
            capture();
        }
    }

    private void capture() {
        if (requested || epoch != RecorderSession.epoch) {
            finish();
            return;
        }
        requested = true;
        long id = getIntent().getLongExtra("sharedCapture", 0);
        if (id != 0) {
            if (id != SharedCapture.activeId()) {
                RecorderSession.reject("画面采集已结束，请重试");
                finish();
            } else
                launch(
                        new Intent(this, RecorderService.class)
                                .putExtra("epoch", epoch)
                                .putExtra("sharedCapture", id));
            return;
        }
        try {
            startActivityForResult(
                    (Build.VERSION.SDK_INT >= 34
                            ? getSystemService(MediaProjectionManager.class)
                                    .createScreenCaptureIntent(
                                            MediaProjectionConfig.createConfigForDefaultDisplay())
                            : getSystemService(MediaProjectionManager.class)
                                    .createScreenCaptureIntent()),
                    42);
        } catch (Exception e) {
            RecorderSession.fail(e.toString());
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 42) return;
        if (result != RESULT_OK || data == null || epoch != RecorderSession.epoch) {
            if (epoch == RecorderSession.epoch) RecorderSession.reject("已取消录制授权");
            finish();
            return;
        }
        launch(
                new Intent(this, RecorderService.class)
                        .putExtra("epoch", epoch)
                        .putExtra("result", result)
                        .putExtra("data", data));
    }

    private void launch(Intent service) {
        try {
            startForegroundService(service);
            started = true;
            long deadline = SystemClock.elapsedRealtime() + 10000;
            main.post(
                    new Runnable() {
                        public void run() {
                            if (RecorderSession.recording()
                                    || RecorderSession.state.equals("error")
                                    || RecorderSession.state.equals("idle")
                                    || epoch != RecorderSession.epoch) {
                                finish();
                                return;
                            }
                            if (SystemClock.elapsedRealtime() > deadline) {
                                RecorderSession.stop(RecorderConsentActivity.this);
                                RecorderSession.fail("录制初始化超时");
                                finish();
                                return;
                            }
                            main.postDelayed(this, 50);
                        }
                    });
        } catch (Exception e) {
            RecorderSession.fail("录制启动失败：" + e.getMessage());
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        if (!started && epoch == RecorderSession.epoch) RecorderSession.reject("已取消录制授权");
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
