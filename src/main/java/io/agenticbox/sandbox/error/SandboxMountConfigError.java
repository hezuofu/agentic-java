package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxMountConfigError extends SandboxMountError {
    public SandboxMountConfigError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.MOUNT_CONFIG_INVALID);
    }
}
