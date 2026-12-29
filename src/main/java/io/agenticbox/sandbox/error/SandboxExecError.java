package io.agenticbox.sandbox.error;

import java.util.Map;

/** Base for exec transport errors with an {@code exec_*} code. */
public class SandboxExecError extends SandboxRuntimeError {
    public SandboxExecError(String message, SandboxErrorCode code) {
        super(message, null, code);
    }

    public SandboxExecError(String message, SandboxErrorCode code, Map<String, Object> details) {
        super(message, details, code);
    }
}
