package io.agenticbox.sandbox.error;

import java.util.Map;

/** Base for local artifact errors with a {@code local_*} code. */
public class SandboxLocalArtifactError extends SandboxArtifactError {
    public SandboxLocalArtifactError(String message, SandboxErrorCode code) {
        super(message, null, code);
    }

    public SandboxLocalArtifactError(String message, SandboxErrorCode code, Map<String, Object> details) {
        super(message, details, code);
    }
}
