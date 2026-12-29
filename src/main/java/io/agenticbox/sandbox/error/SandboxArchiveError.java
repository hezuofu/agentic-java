package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxArchiveError extends SandboxError {
    public SandboxArchiveError(String message) {
        super(message, SandboxErrorCode.ARCHIVE_ERROR);
    }

    public SandboxArchiveError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.ARCHIVE_ERROR, details);
    }
}
