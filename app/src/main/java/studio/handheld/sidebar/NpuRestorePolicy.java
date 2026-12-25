package studio.handheld.sidebar;

/** Pure, host-only policy shared by boot observation and runtime recovery. */
final class NpuRestorePolicy {
    enum Step {
        OFF,
        WAIT_DRIVER,
        WAIT_USER,
        CHECK,
        CHECKING,
        BLOCKED,
        READY
    }

    static boolean eligible(
            boolean installed, boolean enabled, boolean optedIn, String saved, String current) {
        return installed && enabled && optedIn && !current.isEmpty() && current.equals(saved);
    }

    static boolean sameBoot(int saved, int now) {
        return now >= 0 && saved == now;
    }

    static Step next(
            boolean desired,
            NpuPlatform.State driver,
            boolean ready,
            boolean checking,
            boolean blocked,
            boolean interactive,
            boolean automaticAllowed) {
        return next(desired, driver, ready, checking, blocked, interactive, automaticAllowed, false);
    }

    static Step next(
            boolean desired,
            NpuPlatform.State driver,
            boolean ready,
            boolean checking,
            boolean blocked,
            boolean interactive,
            boolean automaticAllowed,
            boolean activating) {
        if (!desired || driver == NpuPlatform.State.UNSUPPORTED) return Step.OFF;
        if (activating) return Step.CHECKING;
        if (driver == NpuPlatform.State.MISSING) return Step.WAIT_DRIVER;
        if (checking) return Step.CHECKING;
        if (ready) return Step.READY;
        if (blocked) return Step.BLOCKED;
        if (!interactive || !automaticAllowed) return Step.WAIT_USER;
        return Step.CHECK;
    }

    static boolean canActivate(NpuPlatform p, boolean automatic, NpuPlatform.State before) {
        return before == NpuPlatform.State.MISSING
                && p.canActivate()
                && (!automatic || p.canRestoreOnBoot());
    }

    static boolean retryJob(Step step, int attempts) {
        return attempts < 4
                && (step == Step.WAIT_DRIVER || step == Step.WAIT_USER || step == Step.CHECK);
    }

    private NpuRestorePolicy() {}
}
