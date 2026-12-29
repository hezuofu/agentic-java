package io.agenticbox.error;

public class SystemError extends AgentsException {
    public SystemError(String message) { super(message); }
    public SystemError(String message, Throwable cause) { super(message, cause); }
}
