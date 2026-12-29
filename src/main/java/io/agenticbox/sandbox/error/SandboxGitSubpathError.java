package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxGitSubpathError extends SandboxGitArtifactError {
    public SandboxGitSubpathError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.GIT_SUBPATH_ERROR);
    }

    public SandboxGitSubpathError(String message) {
        this(message, null);
    }
}
