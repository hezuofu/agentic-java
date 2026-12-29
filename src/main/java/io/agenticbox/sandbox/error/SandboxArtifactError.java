package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxArtifactError extends SandboxError {
    public SandboxArtifactError(String message) {
        super(message, SandboxErrorCode.ARTIFACT_ERROR);
    }

    public SandboxArtifactError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.ARTIFACT_ERROR, details);
    }

    public SandboxArtifactError(String message, Map<String, Object> details, SandboxErrorCode code) {
        super(message, code == null ? SandboxErrorCode.ARTIFACT_ERROR : code, details);
    }
}
