package io.agenticbox.utils;

import io.agenticbox.error.ModelBehaviorException;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Final-output redaction helpers mirroring {@code src/utils/finalOutputError.ts}.
 *
 * <p>When model-data logging is disabled, a schema-validation failure must not leak the
 * offending payload; the error is replaced by a {@link RedactedFinalOutputException} carrying
 * the standard redacted message. The TypeScript implementation reads a {@code logger}
 * {@code dontLogModelData} flag; the Java shim accepts that flag as a parameter instead of
 * introducing global mutable logging state.
 */
public final class FinalOutputRedaction {
    public static final String REDACTED_FINAL_OUTPUT_ERROR_MESSAGE =
            "Invalid output type: final assistant output did not match the expected schema.";

    private FinalOutputRedaction() {}

    /** Creates the standard redacted final-output error. */
    public static ModelBehaviorException createRedactedFinalOutputError() {
        return new RedactedFinalOutputException(REDACTED_FINAL_OUTPUT_ERROR_MESSAGE);
    }

    /** Returns {@code true} when an error is one of the redacted final-output errors. */
    public static boolean isDataRedactedError(Throwable error) {
        return error instanceof RedactedFinalOutputException;
    }

    /**
     * Runs {@code callback}, replacing thrown errors with a redacted error when model-data
     * logging was disabled at entry and stayed disabled.
     */
    public static <T> T processFinalOutputWithRedaction(Supplier<T> callback, boolean dontLogModelData) {
        Objects.requireNonNull(callback, "callback");
        boolean redactFromStart = dontLogModelData;
        try {
            return callback.get();
        } catch (Throwable error) {
            if (!redactFromStart && !dontLogModelData) {
                throw error;
            }
            throw createRedactedFinalOutputError();
        }
    }

    /** The concrete redacted final-output error type. */
    public static class RedactedFinalOutputException extends ModelBehaviorException {
        public RedactedFinalOutputException(String message) {
            super(message);
        }
    }
}
