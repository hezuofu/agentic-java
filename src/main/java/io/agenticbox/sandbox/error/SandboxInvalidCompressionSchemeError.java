package io.agenticbox.sandbox.error;

import java.util.Map;

/**
 * Raised when an archive compression scheme is not supported. Mirrors
 * {@code SandboxInvalidCompressionSchemeError} in {@code sandbox/errors.ts}, which pins the code to
 * {@code invalid_compression_scheme} so callers do not have to pass it.
 */
public class SandboxInvalidCompressionSchemeError extends SandboxError {

    public SandboxInvalidCompressionSchemeError(String message) {
        super(message, SandboxErrorCode.INVALID_COMPRESSION_SCHEME);
    }

    public SandboxInvalidCompressionSchemeError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.INVALID_COMPRESSION_SCHEME, details);
    }
}
