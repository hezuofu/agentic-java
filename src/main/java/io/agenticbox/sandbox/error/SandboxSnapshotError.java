package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxSnapshotError extends SandboxError {
    public SandboxSnapshotError(String message) {
        super(message, SandboxErrorCode.SNAPSHOT_ERROR);
    }

    public SandboxSnapshotError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.SNAPSHOT_ERROR, details);
    }

    public SandboxSnapshotError(String message, Map<String, Object> details, SandboxErrorCode code) {
        super(message, code == null ? SandboxErrorCode.SNAPSHOT_ERROR : code, details);
    }

    public SandboxSnapshotError(String message, Map<String, Object> details, Throwable cause) {
        super(message, SandboxErrorCode.SNAPSHOT_ERROR, details, cause);
    }
}
