package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxApplyPatchDiffError extends SandboxApplyPatchError {
    public SandboxApplyPatchDiffError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.APPLY_PATCH_INVALID_DIFF);
    }

    public SandboxApplyPatchDiffError(String message) {
        this(message, null);
    }
}
