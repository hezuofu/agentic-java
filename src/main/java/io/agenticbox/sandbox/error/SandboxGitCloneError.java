package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxGitCloneError extends SandboxGitArtifactError {
    public SandboxGitCloneError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.GIT_CLONE_ERROR);
    }

    public SandboxGitCloneError(String message) {
        this(message, null);
    }

    public SandboxGitCloneError(String message, Map<String, Object> details, Throwable cause) {
        super(message, details, SandboxErrorCode.GIT_CLONE_ERROR, cause);
    }
}
