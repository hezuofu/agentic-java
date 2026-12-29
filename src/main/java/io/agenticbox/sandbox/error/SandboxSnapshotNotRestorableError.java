package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxSnapshotNotRestorableError extends SandboxSnapshotError {
    public SandboxSnapshotNotRestorableError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.SNAPSHOT_NOT_RESTORABLE);
    }
}
