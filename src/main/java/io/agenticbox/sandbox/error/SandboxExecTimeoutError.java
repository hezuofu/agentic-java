package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxExecTimeoutError extends SandboxExecError {
    public SandboxExecTimeoutError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.EXEC_TIMEOUT, details);
    }
}
