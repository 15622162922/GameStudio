package studio.handheld.sidebar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import studio.handheld.sidebar.plugins.EnginePacks;

/**
 * Boot is a bounded observation only. Do not bootstrap the console, native libraries, foreground
 * services or screen sharing from a broadcast.
 */
public final class NpuRestoreReceiver extends BroadcastReceiver {
    static final String PREFS = "frame_compute";

    static int boot(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    static String stamp(EnginePacks packs) {
        return Build.FINGERPRINT + "|" + packs.visualStamp();
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action);
        if (!boot && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        SharedPreferences prefs = c.getSharedPreferences(PREFS, 0);
        if (!eligible(c, prefs)) return;
        String reason = boot ? "boot" : "update";
        String state = DeviceAdapter.create(c).interpolation().platform().read().name();
        prefs.edit()
                .putString("event", reason)
                .putString("eventState", state)
                .putInt("eventBoot", boot(c))
                .putLong("eventTime", System.currentTimeMillis())
                .putInt("jobAttempts", 0)
                .remove("jobResult")
                .apply();
        NpuRestoreJob.schedule(c);
    }

    static boolean eligible(Context c, SharedPreferences prefs) {
        if (!prefs.getBoolean("restoreOnBoot", false)) return false;
        SharedPreferences registry = c.getSharedPreferences("package_registry_v1", 0);
        boolean enabled =
                registry.getBoolean("enabled.official.core", true)
                        && registry.getBoolean("enabled." + EnginePacks.VISUAL, false);
        EnginePacks packs = EnginePacks.get(c);
        return NpuRestorePolicy.eligible(
                        packs.installed(EnginePacks.VISUAL),
                        enabled,
                        true,
                        prefs.getString("stamp", ""),
                        stamp(packs))
                && DeviceAdapter.create(c).interpolation().policy()
                        == InterpolationAdapter.Policy.SWITCH;
    }
}
