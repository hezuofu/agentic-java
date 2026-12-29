package io.agenticbox.error;

public class ToolCallException extends AgentsException {
    public ToolCallException(String message) { super(message); }
    public ToolCallException(String message, Throwable error) { super(message, error); }
    public Throwable error() { return getCause(); }
}
