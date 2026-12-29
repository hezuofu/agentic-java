package io.agenticbox.error;

public class MaxTurnsExceededException extends AgentsException {
    public MaxTurnsExceededException(String message) { super(message); }
    public MaxTurnsExceededException(String message, Throwable cause) { super(message, cause); }
}
