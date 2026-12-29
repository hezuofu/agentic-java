package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxGitMissingInImageError extends SandboxGitArtifactError {
    public SandboxGitMissingInImageError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.GIT_MISSING_IN_IMAGE);
    }

    public SandboxGitMissingInImageError(String message) {
        this(message, null);
    }
}
