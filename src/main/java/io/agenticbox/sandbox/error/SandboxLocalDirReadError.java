package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxLocalDirReadError extends SandboxLocalArtifactError {
    public SandboxLocalDirReadError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.LOCAL_DIR_READ_ERROR, details);
    }
}
