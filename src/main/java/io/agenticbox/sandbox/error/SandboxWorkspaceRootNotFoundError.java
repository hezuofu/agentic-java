package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxWorkspaceRootNotFoundError extends SandboxWorkspaceError {
    public SandboxWorkspaceRootNotFoundError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.WORKSPACE_ROOT_NOT_FOUND, details);
    }
}
