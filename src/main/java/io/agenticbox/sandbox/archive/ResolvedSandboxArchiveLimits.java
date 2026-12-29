package io.agenticbox.sandbox.archive;

/**
 * Fully resolved archive limits with defaults applied. Mirrors
 * {@code ResolvedSandboxArchiveLimits} in client.ts.
 */
public record ResolvedSandboxArchiveLimits(long maxInputBytes, long maxExtractedBytes, long maxMembers) {
}
