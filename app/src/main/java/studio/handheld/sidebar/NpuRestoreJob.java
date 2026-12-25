package studio.handheld.sidebar;

import android.app.job.*;
import android.content.*;
import android.os.*;

/** One bounded post-boot check, independent of the sidebar and console UI. */
public final class NpuRestoreJob extends JobService {
    private static final int ID = 0x4e5055;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private JobParameters running;
    private long deadline;

    static void schedule(Context context) {
        JobInfo job =
                new JobInfo.Builder(ID, new ComponentName(context, NpuRestoreJob.class))
                        .setBackoffCriteria(15000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                        .build();
        if (context.getSystemService(JobScheduler.class).schedule(job)
                != JobScheduler.RESULT_SUCCESS)
            android.util.Log.w("OdinNpu", "Recovery job was not scheduled");
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        SharedPreferences prefs = getSharedPreferences(NpuRestoreReceiver.PREFS, 0);
        int count = prefs.getInt("jobAttempts", 0);
        if (count >= 4 || !NpuRestoreReceiver.eligible(this, prefs)) return false;
        prefs.edit().putInt("jobAttempts", count + 1).apply();
        running = params;
        deadline = SystemClock.elapsedRealtime() + 90000;
        handler.post(this::check);
        return true;
    }

    private void check() {
        if (running == null) return;
        SharedPreferences prefs = getSharedPreferences(NpuRestoreReceiver.PREFS, 0);
        boolean retry = false;
        if (NpuRestoreReceiver.eligible(this, prefs)) {
            NpuRestorePolicy.Step step = FrameCompute.recover(getApplicationContext());
            if (step == NpuRestorePolicy.Step.CHECKING
                    && SystemClock.elapsedRealtime() < deadline) {
                handler.postDelayed(this::check, 500);
                return;
            }
            prefs.edit().putString("jobResult", step.name()).apply();
            retry = NpuRestorePolicy.retryJob(step, prefs.getInt("jobAttempts", 0));
            android.util.Log.i("OdinNpu", "Recovery check=" + step + " retry=" + retry);
        }
        JobParameters done = running;
        running = null;
        jobFinished(done, retry);
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        running = null;
        handler.removeCallbacksAndMessages(null);
        return false;
    }
}
