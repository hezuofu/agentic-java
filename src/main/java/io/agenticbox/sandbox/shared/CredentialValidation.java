package io.agenticbox.sandbox.shared;

import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxMountError;
import java.util.Map;

/**
 * Access-key/secret-key pairing rules. Mirrors {@code validateCredentialPair} and the
 * {@code CredentialPairValidation} shape from {@code sandbox/shared/credentials.ts}.
 *
 * <p>A pair is valid when both halves are absent or both halves are present; a lone access key or a
 * lone secret is a configuration error. The TypeScript guard uses truthiness, so an empty string
 * counts as absent — the same rule applies here.</p>
 */
public final class CredentialValidation {

    /**
     * The credential halves to validate.
     *
     * @param accessKeyId     the access key, {@code null}/empty when absent
     * @param secretAccessKey the secret key, {@code null}/empty when absent
     * @param message         the error message used when only one half is present
     * @param details         optional structured error details
     * @param code            optional error code, {@code MOUNT_CONFIG_INVALID} when absent
     */
    public record CredentialPairValidation(
            String accessKeyId,
            String secretAccessKey,
            String message,
            Map<String, Object> details,
            SandboxErrorCode code) {

        public CredentialPairValidation {
            if (message == null || message.isEmpty()) {
                throw new IllegalArgumentException("message must be a non-empty string");
            }
        }
    }

    private CredentialValidation() {
    }

    /**
     * Throws when exactly one half of the pair is present.
     *
     * <p>TypeScript passes {@code code} straight through, and {@code SandboxMountError} already
     * defaults a missing code to {@code MOUNT_CONFIG_INVALID}; the JVM overloads make that default
     * explicit here.</p>
     */
    public static void validate(
            String accessKeyId,
            String secretAccessKey,
            String message,
            Map<String, Object> details,
            SandboxErrorCode code) {
        if (present(accessKeyId) == present(secretAccessKey)) {
            return;
        }
        if (code == null) {
            throw new SandboxMountError(message, details);
        }
        throw new SandboxMountError(message, details, code);
    }

    /** {@link #validate(String, String, String, Map, SandboxErrorCode)} for a record argument. */
    public static void validate(CredentialPairValidation validation) {
        validate(validation.accessKeyId(), validation.secretAccessKey(),
                validation.message(), validation.details(), validation.code());
    }

    private static boolean present(String value) {
        return value != null && !value.isEmpty();
    }
}
