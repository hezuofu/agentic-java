package io.agenticbox.runner;

/**
 * A run error handler, mirroring {@code RunErrorHandler} in {@code src/runner/errorHandlers.ts}.
 *
 * <p>Returning {@code null} is the TypeScript {@code void} case: the handler declined, so the run
 * keeps failing.</p>
 */
@FunctionalInterface
public interface RunErrorHandler {
    RunErrorHandlerResult handle(RunErrorHandlerInput input) throws Exception;
}
