package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxPtySessionNotFoundError extends SandboxPtyError {
    public SandboxPtySessionNotFoundError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.PTY_SESSION_NOT_FOUND);
    }
}
