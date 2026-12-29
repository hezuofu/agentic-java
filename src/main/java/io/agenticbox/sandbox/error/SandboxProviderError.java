package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxProviderError extends SandboxError {
    public SandboxProviderError(String message) {
        super(message, SandboxErrorCode.PROVIDER_ERROR);
    }

    public SandboxProviderError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.PROVIDER_ERROR, details);
    }
}
