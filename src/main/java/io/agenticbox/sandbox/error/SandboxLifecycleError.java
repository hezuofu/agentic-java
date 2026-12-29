package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxLifecycleError extends SandboxError {
    public SandboxLifecycleError(String message) {
        super(message, SandboxErrorCode.LIFECYCLE_ERROR);
    }

    public SandboxLifecycleError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.LIFECYCLE_ERROR, details);
    }
}
