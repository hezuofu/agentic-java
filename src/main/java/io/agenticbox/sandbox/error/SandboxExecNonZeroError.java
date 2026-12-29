package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxExecNonZeroError extends SandboxExecError {
    public SandboxExecNonZeroError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.EXEC_NONZERO, details);
    }
}
