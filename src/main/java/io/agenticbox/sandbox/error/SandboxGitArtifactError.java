package io.agenticbox.sandbox.error;

import java.util.Map;

/**
 * Base for git artifact failures. The concrete code is one of
 * {@code git_missing_in_image / git_clone_error / git_subpath_error / git_copy_error}.
 */
public class SandboxGitArtifactError extends SandboxArtifactError {
    public SandboxGitArtifactError(String message, SandboxErrorCode code, Map<String, Object> details) {
        super(message, details, code == null ? SandboxErrorCode.GIT_CLONE_ERROR : code);
    }

    public SandboxGitArtifactError(String message, Map<String, Object> details, SandboxErrorCode code) {
        super(message, details, code == null ? SandboxErrorCode.GIT_CLONE_ERROR : code);
    }

    public SandboxGitArtifactError(
        String message, SandboxErrorCode code, Map<String, Object> details, Throwable cause
    ) {
        super(message, details, code == null ? SandboxErrorCode.GIT_CLONE_ERROR : code);
        if (cause != null) {
            initCause(cause);
        }
    }

    public SandboxGitArtifactError(
        String message, Map<String, Object> details, SandboxErrorCode code, Throwable cause
    ) {
        super(message, details, code == null ? SandboxErrorCode.GIT_CLONE_ERROR : code);
        if (cause != null) {
            initCause(cause);
        }
    }

    public SandboxGitArtifactError(String message, Map<String, Object> details, Throwable cause) {
        this(message, SandboxErrorCode.GIT_CLONE_ERROR, details, cause);
    }
}
