package io.agenticbox.sandbox.error;

import java.util.Map;

/** Raised when a sandbox feature is intentionally not available on this host/runtime. */
public class SandboxUnsupportedFeatureError extends SandboxError {
    public SandboxUnsupportedFeatureError(String message) {
        super(message, SandboxErrorCode.UNSUPPORTED_FEATURE);
    }

    public SandboxUnsupportedFeatureError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.UNSUPPORTED_FEATURE, details);
    }
}
