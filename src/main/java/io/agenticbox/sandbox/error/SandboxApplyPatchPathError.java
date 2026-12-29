package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxApplyPatchPathError extends SandboxApplyPatchError {
    public SandboxApplyPatchPathError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.APPLY_PATCH_INVALID_PATH);
    }

    public SandboxApplyPatchPathError(String message) {
        this(message, null);
    }
}
