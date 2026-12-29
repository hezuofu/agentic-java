package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxLocalFileReadError extends SandboxLocalArtifactError {
    public SandboxLocalFileReadError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.LOCAL_FILE_READ_ERROR, details);
    }
}
