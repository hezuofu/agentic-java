package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxApplyPatchDecodeError extends SandboxApplyPatchError {
    public SandboxApplyPatchDecodeError(String message, Map<String, Object> details) {
        super(message, details, SandboxErrorCode.APPLY_PATCH_DECODE_ERROR);
    }

    public SandboxApplyPatchDecodeError(String message) {
        this(message, null);
    }
}
