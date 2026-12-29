package io.agenticbox.sandbox.archive;

import io.agenticbox.error.UserError;

/**
 * Resolves and validates {@link SandboxArchiveLimits}. Mirrors
 * {@code resolveSandboxArchiveLimits} and {@code validateSandboxArchiveLimits}
 * in client.ts.
 */
public final class ArchiveLimits {
    public static final long DEFAULT_MAX_INPUT_BYTES = 1024L * 1024 * 1024;
    public static final long DEFAULT_MAX_EXTRACTED_BYTES = 4L * 1024 * 1024 * 1024;
    public static final long DEFAULT_MAX_MEMBERS = 100_000;

    private ArchiveLimits() {}

    /** Resolves the given limits, applying defaults; {@code null} input returns null. */
    public static ResolvedSandboxArchiveLimits resolve(SandboxArchiveLimits limits) {
        if (limits == null) {
            return null;
        }
        validate(limits);
        return new ResolvedSandboxArchiveLimits(
                limits.maxInputBytes() == null ? DEFAULT_MAX_INPUT_BYTES : limits.maxInputBytes(),
                limits.maxExtractedBytes() == null ? DEFAULT_MAX_EXTRACTED_BYTES : limits.maxExtractedBytes(),
                limits.maxMembers() == null ? DEFAULT_MAX_MEMBERS : limits.maxMembers());
    }

    public static void validate(SandboxArchiveLimits limits) {
        if (limits == null) {
            return;
        }
        validatePositive("maxInputBytes", limits.maxInputBytes());
        validatePositive("maxExtractedBytes", limits.maxExtractedBytes());
        validatePositive("maxMembers", limits.maxMembers());
    }

    private static void validatePositive(String name, Long value) {
        if (value == null) {
            return;
        }
        if (value < 1) {
            throw new UserError("archiveLimits." + name + " must be at least 1.");
        }
    }
}
