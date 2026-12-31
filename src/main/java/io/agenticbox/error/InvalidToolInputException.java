package io.agenticbox.error;

/**
 * Thrown when a model produces invalid tool input. Mirrors {@code InvalidToolInputError} in
 * {@code errors.ts}: a {@link ModelBehaviorException} carrying the original validation error and
 * the tool-invocation context that failed.
 *
 * <p>The runner itself resolves invalid input through the reference's non-fatal path (a
 * recoverable tool result or {@code RunException}), so this type is primarily the public error
 * face for adapters and applications that validate tool input themselves; the TS
 * {@code fatal} escalation (async Standard Schema validation) has no JVM analogue.</p>
 */
public class InvalidToolInputException extends ModelBehaviorException {

    private final Throwable originalError;
    private final ToolInvocationErrorContext toolInvocation;

    public InvalidToolInputException(String message) {
        this(message, null, null, null);
    }

    public InvalidToolInputException(String message, Throwable originalError) {
        this(message, originalError, null, null);
    }

    public InvalidToolInputException(
            String message,
            Throwable originalError,
            ToolInvocationErrorContext toolInvocation,
            Throwable cause) {
        super(message, cause);
        this.originalError = originalError;
        this.toolInvocation = toolInvocation;
    }

    /** The original error thrown during validation, if any. */
    public Throwable originalError() {
        return originalError;
    }

    /** Context from the tool invocation that failed, if any. */
    public ToolInvocationErrorContext toolInvocation() {
        return toolInvocation;
    }
}
