package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxMountCommandError extends SandboxMountError {
    public SandboxMountCommandError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.MOUNT_FAILED);
    }
}
