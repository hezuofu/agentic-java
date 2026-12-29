package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxApplyPatchFileNotFoundError extends SandboxApplyPatchError {
    public SandboxApplyPatchFileNotFoundError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.APPLY_PATCH_FILE_NOT_FOUND);
    }

    public SandboxApplyPatchFileNotFoundError(String message) {
        this(message, null);
    }
}
