package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxConfigError extends SandboxConfigurationError {
    public SandboxConfigError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.SANDBOX_CONFIG_INVALID);
    }
}
