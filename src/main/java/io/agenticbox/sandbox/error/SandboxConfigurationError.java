package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxConfigurationError extends SandboxError {
    public SandboxConfigurationError(String message) {
        super(message, SandboxErrorCode.CONFIGURATION_ERROR);
    }

    public SandboxConfigurationError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.CONFIGURATION_ERROR, details);
    }

    public SandboxConfigurationError(String message, Map<String, Object> details, SandboxErrorCode code) {
        super(message, code == null ? SandboxErrorCode.CONFIGURATION_ERROR : code, details);
    }
}
