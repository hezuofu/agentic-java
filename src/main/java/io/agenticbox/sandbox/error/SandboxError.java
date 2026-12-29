package io.agenticbox.sandbox.error;

import io.agenticbox.error.UserError;
import java.util.Map;
import java.util.Objects;

/**
 * Base class for sandbox errors. Mirrors the TypeScript {@code SandboxError}
 * which extends {@code UserError} and carries a machine-readable code plus
 * optional structured details.
 */
public class SandboxError extends UserError {
    private static final Map<SandboxErrorCode, Boolean> RETRYABILITY_BY_CODE = Map.ofEntries(
        Map.entry(SandboxErrorCode.CONFIGURATION_ERROR, false),
        Map.entry(SandboxErrorCode.UNSUPPORTED_FEATURE, false),
        Map.entry(SandboxErrorCode.PATH_RESOLUTION_ERROR, false),
        Map.entry(SandboxErrorCode.INVALID_MANIFEST_PATH, false),
        Map.entry(SandboxErrorCode.INVALID_COMPRESSION_SCHEME, false),
        Map.entry(SandboxErrorCode.EXPOSED_PORT_UNAVAILABLE, false),
        Map.entry(SandboxErrorCode.EXEC_NONZERO, false),
        Map.entry(SandboxErrorCode.EXEC_TIMEOUT, false),
        Map.entry(SandboxErrorCode.PTY_SESSION_NOT_FOUND, false),
        Map.entry(SandboxErrorCode.APPLY_PATCH_INVALID_PATH, false),
        Map.entry(SandboxErrorCode.APPLY_PATCH_INVALID_DIFF, false),
        Map.entry(SandboxErrorCode.APPLY_PATCH_FILE_NOT_FOUND, false),
        Map.entry(SandboxErrorCode.APPLY_PATCH_DECODE_ERROR, false),
        Map.entry(SandboxErrorCode.WORKSPACE_READ_NOT_FOUND, false),
        Map.entry(SandboxErrorCode.WORKSPACE_WRITE_TYPE_ERROR, false),
        Map.entry(SandboxErrorCode.WORKSPACE_ROOT_NOT_FOUND, false),
        Map.entry(SandboxErrorCode.GIT_MISSING_IN_IMAGE, false),
        Map.entry(SandboxErrorCode.GIT_SUBPATH_ERROR, false),
        Map.entry(SandboxErrorCode.MOUNT_MISSING_TOOL, false),
        Map.entry(SandboxErrorCode.MOUNT_CONFIG_INVALID, false),
        Map.entry(SandboxErrorCode.SKILLS_CONFIG_INVALID, false),
        Map.entry(SandboxErrorCode.SANDBOX_CONFIG_INVALID, false),
        Map.entry(SandboxErrorCode.SNAPSHOT_NOT_RESTORABLE, false)
    );

    private final SandboxErrorCode code;
    private final Map<String, Object> details;
    private final Boolean retryable;

    public SandboxError(String message) {
        this(message, SandboxErrorCode.RUNTIME_ERROR, null, null);
    }

    public SandboxError(String message, SandboxErrorCode code) {
        this(message, code, null, null);
    }

    public SandboxError(String message, SandboxErrorCode code, Map<String, Object> details) {
        this(message, code, details, null);
    }

    public SandboxError(String message, SandboxErrorCode code, Map<String, Object> details, Throwable cause) {
        super(message, cause);
        this.code = Objects.requireNonNull(code, "code");
        this.details = details;
        this.retryable = inferRetryability(code, details);
    }

    public SandboxErrorCode code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }

    /** {@code null} means unknown; callers should not retry automatically. */
    public Boolean retryable() {
        return retryable;
    }

    private static Boolean inferRetryability(SandboxErrorCode code, Map<String, Object> details) {
        if (details != null) {
            Object retryable = details.get("retryable");
            if (retryable instanceof Boolean bool) {
                return bool;
            }
        }
        return RETRYABILITY_BY_CODE.get(code);
    }
}
