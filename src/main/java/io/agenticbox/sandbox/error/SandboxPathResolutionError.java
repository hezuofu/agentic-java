package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxPathResolutionError extends SandboxError {
    public SandboxPathResolutionError(String message) {
        super(message, SandboxErrorCode.PATH_RESOLUTION_ERROR);
    }

    public SandboxPathResolutionError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.PATH_RESOLUTION_ERROR, details);
    }
}
