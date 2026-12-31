package io.agenticbox.error;

/**
 * Thrown when a function tool returns a value that does not match its runtime output schema.
 * Mirrors {@code InvalidToolOutputError}.
 *
 * <p>The validation failure and the offending tool output are kept so callers can report the
 * original cause without re-validating.</p>
 */
public class InvalidToolOutputException extends UserError {

    private final Throwable originalError;
    private final ToolOutputErrorContext toolOutput;

    public InvalidToolOutputException(String message) {
        this(message, null, null, null);
    }

    public InvalidToolOutputException(String message, Throwable originalError) {
        this(message, originalError, null, null);
    }

    public InvalidToolOutputException(
            String message,
            Throwable originalError,
            ToolOutputErrorContext toolOutput,
            Throwable cause) {
        super(message, cause);
        this.originalError = originalError;
        this.toolOutput = toolOutput;
    }

    /** The error thrown during validation, if any. */
    public Throwable originalError() {
        return originalError;
    }

    /** Context from the tool output that failed validation, if any. */
    public ToolOutputErrorContext toolOutput() {
        return toolOutput;
    }
}
