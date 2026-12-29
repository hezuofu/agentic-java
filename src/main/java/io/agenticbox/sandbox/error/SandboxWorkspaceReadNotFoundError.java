package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxWorkspaceReadNotFoundError extends SandboxWorkspaceError {
    public SandboxWorkspaceReadNotFoundError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.WORKSPACE_READ_NOT_FOUND, details);
    }
}
