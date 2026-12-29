package io.agenticbox.error;

import java.util.Objects;

public final class ToolTimeoutException extends AgentsException {
    private final String toolName;
    private final long timeoutMs;

    public ToolTimeoutException(String toolName, long timeoutMs) {
        super("Tool '" + Objects.requireNonNull(toolName, "toolName")
            + "' timed out after " + timeoutMs + "ms.");
        this.toolName = toolName;
        this.timeoutMs = timeoutMs;
    }

    public String toolName() { return toolName; }
    public long timeoutMs() { return timeoutMs; }
}
