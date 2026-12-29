package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxSnapshotRestoreError extends SandboxSnapshotError {
    public SandboxSnapshotRestoreError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.SNAPSHOT_RESTORE_ERROR);
    }
}
