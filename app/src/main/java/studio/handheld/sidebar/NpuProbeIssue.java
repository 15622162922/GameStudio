package studio.handheld.sidebar;

/** A status for UI and bus clients. Keep the original exception separately for diagnostics. */
enum NpuProbeIssue {
    NO_DEVICE("cdspMissing", "未检测到 cDSP 驱动"),
    TIMEOUT("timeout", "自检超时 · 已暂停自动重试"),
    LOAD("engineLoad", "NPU 引擎加载失败"),
    NUMERIC("numerical", "模型数值校验未通过"),
    INFERENCE("inference", "NPU 初始化或推理失败");
    final String code, label;

    NpuProbeIssue(String code, String label) {
        this.code = code;
        this.label = label;
    }

    static final class NumericalMismatch extends IllegalStateException {
        NumericalMismatch() {
            super("Numerical validation failed");
        }
    }

    static NpuProbeIssue classify(Throwable root, boolean missingCdsp) {
        if (root instanceof NumericalMismatch) return NUMERIC;
        if (root instanceof LinkageError
                || root instanceof java.io.IOException
                || root instanceof ReflectiveOperationException
                || root instanceof SecurityException
                || root instanceof IllegalStateException) return LOAD;
        return missingCdsp ? NO_DEVICE : INFERENCE;
    }
}
