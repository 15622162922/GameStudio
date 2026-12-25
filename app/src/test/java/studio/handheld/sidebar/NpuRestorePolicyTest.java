package studio.handheld.sidebar;

import static org.junit.Assert.*;
import static studio.handheld.sidebar.NpuPlatform.State.*;
import static studio.handheld.sidebar.NpuRestorePolicy.Step.*;
import org.junit.Test;

public class NpuRestorePolicyTest {
    @Test
    public void permissionDoesNotSurviveAgentOrFirmwareChanges() {
        assertTrue(NpuRestorePolicy.eligible(true, true, true, "fp|old", "fp|old"));
        assertFalse(NpuRestorePolicy.eligible(true, true, true, "fp|old", "fp|new"));
        assertFalse(NpuRestorePolicy.eligible(true, true, true, "fp|old", "fp2|old"));
        assertFalse(NpuRestorePolicy.eligible(true, true, true, "", ""));
    }

    @Test
    public void removedDisabledOrOptedOutMustNeverRestore() {
        for (int bits = 0; bits < 8; bits++) {
            assertEquals(
                    bits == 7,
                    NpuRestorePolicy.eligible(
                            (bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, "key", "key"));
        }
    }

    @Test
    public void manualRequestOnlyRestoresDuringSameBoot() {
        assertTrue(NpuRestorePolicy.sameBoot(6, 6));
        assertFalse(NpuRestorePolicy.sameBoot(6, 7));
        assertFalse(NpuRestorePolicy.sameBoot(-1, -1));
    }

    @Test
    public void lockedOrLazyDevicesDoNotProbe() {
        assertEquals(
                WAIT_USER, NpuRestorePolicy.next(true, PRESENT, false, false, false, false, true));
        assertEquals(
                WAIT_USER, NpuRestorePolicy.next(true, UNKNOWN, false, false, false, true, false));
        assertEquals(
                OFF, NpuRestorePolicy.next(true, UNSUPPORTED, false, false, false, true, true));
        assertEquals(OFF, NpuRestorePolicy.next(false, PRESENT, false, false, false, true, true));
    }

    @Test
    public void confirmedLossOutranksAnOldSuccessOrAnInflightProbe() {
        assertEquals(
                WAIT_DRIVER, NpuRestorePolicy.next(true, MISSING, true, false, false, true, true));
        assertEquals(
                WAIT_DRIVER, NpuRestorePolicy.next(true, MISSING, false, true, false, true, true));
        assertEquals(CHECK, NpuRestorePolicy.next(true, PRESENT, false, false, false, true, true));
        assertEquals(
                CHECKING, NpuRestorePolicy.next(true, PRESENT, false, true, false, true, true));
        assertEquals(READY, NpuRestorePolicy.next(true, PRESENT, true, false, false, true, true));
    }

    @Test
    public void crashedOrTimedOutProbesWaitForExplicitRetry() {
        assertEquals(BLOCKED, NpuRestorePolicy.next(true, PRESENT, false, false, true, true, true));
        assertEquals(BLOCKED, NpuRestorePolicy.next(true, UNKNOWN, false, false, true, true, true));
    }

    @Test
    public void discoveryIsNotDriverAuthority() {
        NpuPlatform external = () -> MISSING;
        assertFalse(NpuRestorePolicy.canActivate(external, false, MISSING));
        assertFalse(NpuRestorePolicy.canActivate(external, true, MISSING));
        assertFalse(external.canRelease());
        assertFalse(external.canRestoreOnBoot());
    }

    @Test
    public void anInteractiveOnlyAdapterCannotBeActivatedFromBoot() {
        NpuPlatform interactive =
                new NpuPlatform() {
                    public State read() {
                        return MISSING;
                    }

                    public boolean canActivate() {
                        return true;
                    }
                };
        assertTrue(NpuRestorePolicy.canActivate(interactive, false, MISSING));
        assertFalse(NpuRestorePolicy.canActivate(interactive, true, MISSING));
        assertFalse(NpuRestorePolicy.canActivate(interactive, false, PRESENT));
        assertFalse(NpuRestorePolicy.canActivate(interactive, false, UNKNOWN));
    }

    @Test
    public void inflightActivationWaitsForTheNodeInsteadOfFailing() {
        assertTrue(NpuRestorePolicy.next(true, MISSING, false, false, false, true, true, true) == CHECKING);
        assertEquals(OFF, NpuRestorePolicy.next(false, MISSING, false, false, false, true, true, true));
        assertEquals(
                OFF, NpuRestorePolicy.next(true, UNSUPPORTED, false, false, false, true, true, true));
        assertEquals(
                WAIT_DRIVER, NpuRestorePolicy.next(true, MISSING, false, false, false, true, true, false));
    }

    @Test
    public void bootRetriesOnlyTransientStatesAndStopsAfterFourChecks() {
        for (NpuRestorePolicy.Step s : NpuRestorePolicy.Step.values()) {
            assertEquals(
                    s == WAIT_DRIVER || s == WAIT_USER || s == CHECK,
                    NpuRestorePolicy.retryJob(s, 1));
            assertFalse(NpuRestorePolicy.retryJob(s, 4));
        }
    }
}
