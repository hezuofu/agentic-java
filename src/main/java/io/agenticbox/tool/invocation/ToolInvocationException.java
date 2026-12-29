package io.agenticbox.tool.invocation;

/**
 * Thrown when a tool invocation cannot be canonically fingerprinted.
 *
 * <p>Messages are deliberately generic and never include raw tool arguments or
 * payload fragments, so sensitive invocation data cannot leak through the
 * exception message.
 */
public final class ToolInvocationException extends RuntimeException {
    public ToolInvocationException(String message) {
        super(message);
    }

    public ToolInvocationException(String message, Throwable cause) {
        super(message, cause);
    }
}
