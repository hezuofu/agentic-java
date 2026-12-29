package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxGitCopyError extends SandboxGitArtifactError {
    public SandboxGitCopyError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.GIT_COPY_ERROR);
    }

    public SandboxGitCopyError(String message) {
        this(message, null);
    }
}
