package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxWorkspaceArchiveReadError extends SandboxWorkspaceError {
    public SandboxWorkspaceArchiveReadError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.WORKSPACE_ARCHIVE_READ_ERROR, details);
    }
}
