package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxWorkspaceArchiveWriteError extends SandboxWorkspaceError {
    public SandboxWorkspaceArchiveWriteError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.WORKSPACE_ARCHIVE_WRITE_ERROR, details);
    }
}
