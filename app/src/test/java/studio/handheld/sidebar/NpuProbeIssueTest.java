package studio.handheld.sidebar;

import org.junit.Test;
import static org.junit.Assert.*;

public class NpuProbeIssueTest {
    @Test
    public void separateDriverAndModelProblems() {
        Exception backend = new Exception("Cannot create device");
        assertSame(NpuProbeIssue.NO_DEVICE, NpuProbeIssue.classify(backend, true));
        assertSame(NpuProbeIssue.INFERENCE, NpuProbeIssue.classify(backend, false));
        assertSame(
                NpuProbeIssue.NUMERIC,
                NpuProbeIssue.classify(new NpuProbeIssue.NumericalMismatch(), true));
    }

    @Test
    public void missingDeviceDoesNotMaskEngineErrors() {
        assertSame(NpuProbeIssue.LOAD, NpuProbeIssue.classify(new UnsatisfiedLinkError(), true));
        assertSame(
                NpuProbeIssue.LOAD,
                NpuProbeIssue.classify(new java.io.FileNotFoundException(), true));
    }
}
