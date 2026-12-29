package io.agenticbox.sandbox.error;

import java.util.Map;

/** Raised when an exposed container port cannot be reached from the host. */
public class SandboxExposedPortUnavailableError extends SandboxRuntimeError {
    public SandboxExposedPortUnavailableError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.EXPOSED_PORT_UNAVAILABLE);
    }

    public SandboxExposedPortUnavailableError(String message) {
        this(message, null);
    }
}
