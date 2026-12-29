package io.agenticbox.sandbox.error;

import java.util.Map;

/** Base for workspace errors with a {@code workspace_*} code. */
public class SandboxWorkspaceError extends SandboxRuntimeError {
    public SandboxWorkspaceError(String message, SandboxErrorCode code) {
        super(message, null, code);
    }

    public SandboxWorkspaceError(String message, SandboxErrorCode code, Map<String, Object> details) {
        super(message, details, code);
    }
}
