package io.agenticbox.error;

public class UserError extends AgentsException {
    public UserError(String message) { super(message); }
    public UserError(String message, Throwable cause) { super(message, cause); }
}
