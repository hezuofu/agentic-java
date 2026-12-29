package io.agenticbox.tools.hosted;

/**
 * Result returned by an {@link Editor} operation, mirroring {@code ApplyPatchResult}
 * in src/editor.ts. A {@code null} result (from the SPI contract) means success
 * with no textual output.
 */
public record ApplyPatchResult(Status status, String output) {
    public enum Status { COMPLETED, FAILED }

    public ApplyPatchResult {
        status = status == null ? Status.COMPLETED : status;
    }

    public static ApplyPatchResult completed(String output) {
        return new ApplyPatchResult(Status.COMPLETED, output);
    }

    public static ApplyPatchResult failed(String output) {
        return new ApplyPatchResult(Status.FAILED, output);
    }
}
