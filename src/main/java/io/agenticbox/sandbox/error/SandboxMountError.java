package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxMountError extends SandboxError {
    public SandboxMountError(String message) {
        super(message, SandboxErrorCode.MOUNT_ERROR);
    }

    public SandboxMountError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.MOUNT_ERROR, details);
    }

    public SandboxMountError(String message, Map<String, Object> details, SandboxErrorCode code) {
        super(message, code == null ? SandboxErrorCode.MOUNT_ERROR : code, details);
    }
}
