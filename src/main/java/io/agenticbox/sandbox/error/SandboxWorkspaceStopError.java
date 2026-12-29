package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxWorkspaceStopError extends SandboxWorkspaceError {
    public SandboxWorkspaceStopError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.WORKSPACE_STOP_ERROR, details);
    }
}
