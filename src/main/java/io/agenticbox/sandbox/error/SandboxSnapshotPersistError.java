package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxSnapshotPersistError extends SandboxSnapshotError {
    public SandboxSnapshotPersistError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.SNAPSHOT_PERSIST_ERROR);
    }
}
