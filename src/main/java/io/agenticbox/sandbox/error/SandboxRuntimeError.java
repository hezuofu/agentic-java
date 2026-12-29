package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxRuntimeError extends SandboxError {
    public SandboxRuntimeError(String message) {
        super(message, SandboxErrorCode.RUNTIME_ERROR);
    }

    public SandboxRuntimeError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.RUNTIME_ERROR, details);
    }

    public SandboxRuntimeError(String message, Map<String, Object> details, SandboxErrorCode code) {
        super(message, code == null ? SandboxErrorCode.RUNTIME_ERROR : code, details);
    }
}
