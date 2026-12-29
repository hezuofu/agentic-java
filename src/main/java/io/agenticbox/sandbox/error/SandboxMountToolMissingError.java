package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxMountToolMissingError extends SandboxMountError {
    public SandboxMountToolMissingError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.MOUNT_MISSING_TOOL);
    }
}
