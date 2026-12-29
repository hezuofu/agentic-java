package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxPtyError extends SandboxError {
    public SandboxPtyError(String message) {
        super(message, SandboxErrorCode.PTY_ERROR);
    }

    public SandboxPtyError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.PTY_ERROR, details);
    }

    public SandboxPtyError(String message, Map<String, Object> details, SandboxErrorCode code) {
        super(message, code == null ? SandboxErrorCode.PTY_ERROR : code, details);
    }
}
