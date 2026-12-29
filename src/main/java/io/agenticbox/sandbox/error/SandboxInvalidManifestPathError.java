package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxInvalidManifestPathError extends SandboxError {
    public SandboxInvalidManifestPathError(String message) {
        super(message, SandboxErrorCode.INVALID_MANIFEST_PATH);
    }

    public SandboxInvalidManifestPathError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.INVALID_MANIFEST_PATH, details);
    }
}
