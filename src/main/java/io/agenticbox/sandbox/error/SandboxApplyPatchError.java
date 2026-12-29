package io.agenticbox.sandbox.error;

import java.util.Map;

/**
 * Base for apply-patch failures. The concrete code is one of
 * {@code apply_patch_invalid_path / apply_patch_invalid_diff / apply_patch_file_not_found / apply_patch_decode_error}.
 */
public class SandboxApplyPatchError extends SandboxError {
    public SandboxApplyPatchError(String message, SandboxErrorCode code, Map<String, Object> details) {
        super(message, code, details);
    }

    public SandboxApplyPatchError(String message, Map<String, Object> details, SandboxErrorCode code) {
        super(message, code, details);
    }

    public SandboxApplyPatchError(
        String message, SandboxErrorCode code, Map<String, Object> details, Throwable cause
    ) {
        super(message, code, details, cause);
    }
}
