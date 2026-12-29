package io.agenticbox.utils;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Result-tuple execution shim mirroring {@code src/utils/safeExecute.ts}.
 *
 * <p>The TypeScript helper returns {@code [Error|null, T|null]}; the Java equivalent is a
 * {@link Result} record with {@code error()}/{@code value()} accessors. Exactly one of the
 * two is normally populated, but a success that yields {@code null} produces a fully empty
 * result (matching {@code [null, null]}).
 */
public final class SafeExecute {
    private SafeExecute() {}

    /** The outcome of a guarded call: {@code error} xor {@code value}. */
    public record Result<T>(Throwable error, T value) {
        public Result {
            if (error != null && value != null) {
                throw new IllegalArgumentException("Result cannot carry both error and value");
            }
        }
    }

    /** Runs {@code fn}, capturing a thrown {@link Throwable} into a {@link Result}. */
    public static <T> Result<T> safeExecute(Supplier<T> fn) {
        Objects.requireNonNull(fn, "fn");
        try {
            return new Result<>(null, fn.get());
        } catch (Throwable error) {
            return new Result<>(error, null);
        }
    }
}
