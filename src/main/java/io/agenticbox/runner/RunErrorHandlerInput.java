package io.agenticbox.runner;

/**
 * The argument an error handler receives, mirroring {@code RunErrorHandlerInput} in
 * {@code src/runner/errorHandlers.ts}.
 *
 * <p>{@code error} is typed as {@link Exception} rather than a union of the three concrete
 * classes; {@link RunErrorHandlers#resolve(Exception)} has already checked that it matches the
 * kind, so a handler can cast safely.</p>
 */
public record RunErrorHandlerInput(Exception error, Object context, RunErrorData runData) {
    public RunErrorHandlerInput {
        if (error == null) {
            throw new NullPointerException("error");
        }
        if (runData == null) {
            throw new NullPointerException("runData");
        }
    }
}
