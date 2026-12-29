package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxWorkspaceWriteTypeError extends SandboxWorkspaceError {
    public SandboxWorkspaceWriteTypeError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.WORKSPACE_WRITE_TYPE_ERROR, details);
    }
}
