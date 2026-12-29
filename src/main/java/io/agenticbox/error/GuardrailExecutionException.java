package io.agenticbox.error;

public class GuardrailExecutionException extends AgentsException {
    public GuardrailExecutionException(String message) { super(message); }
    public GuardrailExecutionException(String message, Throwable error) { super(message, error); }
    public Throwable error() { return getCause(); }
}
