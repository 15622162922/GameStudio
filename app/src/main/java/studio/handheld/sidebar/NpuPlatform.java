package studio.handheld.sidebar;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

/**
 * A device adapter supplies a trusted device capability, never a plugin-defined command. Detection,
 * authority over power and successful inference are distinct.
 */
public interface NpuPlatform {
    enum State {
        UNSUPPORTED,
        MISSING,
        PRESENT,
        UNKNOWN
    }

    State read();

    default String provider() {
        return "runtime";
    }

    default boolean canActivate() {
        return false;
    }

    default boolean canRelease() {
        return false;
    }

    default boolean canRestoreOnBoot() {
        return false;
    }

    // A future OEM implementation may opt in to managing a host-owned lease.
    // Never release externally acquired hardware. Re-read after an accepted request.
    default boolean requestActivation() {
        return false;
    }

    default void releaseActivation() {}

    // True while an accepted host request is still running in the background.
    default boolean isActivating() {
        return false;
    }

    default String activationError() {
        return "";
    }

    NpuPlatform RUNTIME = () -> State.UNKNOWN;
    NpuPlatform UNSUPPORTED = () -> State.UNSUPPORTED;
    NpuPlatform ODIN_PORTAL =
            new NpuPlatform() {
                @Override
                public String provider() {
                    return "odin3Portal.cdsp";
                }

                @Override
                public State read() {
                    try {
                        Os.stat("/dev/fastrpc-cdsp");
                        return State.PRESENT;
                    } catch (ErrnoException ex) {
                        return ex.errno == OsConstants.ENOENT ? State.MISSING : State.UNKNOWN;
                    } catch (SecurityException restricted) {
                        return State.UNKNOWN;
                    }
                }

                @Override
                public boolean canActivate() {
                    return OdinCdspActivator.supported();
                }

                @Override
                public boolean canRestoreOnBoot() {
                    return OdinCdspActivator.supported();
                }

                @Override
                public boolean requestActivation() {
                    return OdinCdspActivator.start();
                }

                @Override
                public boolean isActivating() {
                    return OdinCdspActivator.isActivating();
                }

                @Override
                public String activationError() {
                    return OdinCdspActivator.lastError();
                }
            };
}
