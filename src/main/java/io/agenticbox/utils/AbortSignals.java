package io.agenticbox.utils;

import java.util.concurrent.CancellationException;

/**
 * Abort-signal shims mirroring the parts of {@code src/utils/abortSignals.ts} that map onto
 * the JVM runtime.
 *
 * <p>{@code isAbortError} recognizes the {@link CancellationException} raised by
 * {@code Cancellation.check()} plus any {@code AbortError}-named exception, while sibling
 * cancellation errors (see {@link #createSiblingCancellationError()}) are deliberately NOT
 * classified as abort errors, matching the TypeScript behavior. The runtime's
 * {@code combineAbortSignals} composition is intentionally not ported: the JVM
 * {@code Cancellation} primitive has no listener channel, so a combined signal would require
 * polling.
 */
public final class AbortSignals {
    private AbortSignals() {}

    /** Returns {@code true} when the throwable represents a request abort. */
    public static boolean isAbortError(Throwable error) {
        if (error == null) {
            return false;
        }
        if (error instanceof CancellationException && !(error instanceof SiblingCancellationException)) {
            return true;
        }
        return "AbortError".equals(error.getClass().getSimpleName());
    }

    /** Creates a sibling-task cancellation error (not an abort error). */
    public static SiblingCancellationException createSiblingCancellationError() {
        return new SiblingCancellationException();
    }

    /** Returns {@code true} for errors produced by {@link #createSiblingCancellationError()}. */
    public static boolean isSiblingCancellationSignal(Throwable error) {
        return error instanceof SiblingCancellationException;
    }

    /** Marks a failure caused by a sibling task failing. */
    public static final class SiblingCancellationException extends RuntimeException {
        public SiblingCancellationException() {
            super("Cancelled because a sibling task failed.");
        }
    }
}
