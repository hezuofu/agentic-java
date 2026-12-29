package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxWorkspaceStartError extends SandboxWorkspaceError {
    public SandboxWorkspaceStartError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.WORKSPACE_START_ERROR, details);
    }
}
