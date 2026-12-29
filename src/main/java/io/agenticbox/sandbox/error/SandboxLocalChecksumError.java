package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxLocalChecksumError extends SandboxLocalArtifactError {
    public SandboxLocalChecksumError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.LOCAL_CHECKSUM_ERROR, details);
    }
}
