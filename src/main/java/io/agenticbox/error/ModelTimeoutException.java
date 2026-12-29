package io.agenticbox.error;

public final class ModelTimeoutException extends AgentsException {
    public static final String CODE = "ETIMEDOUT";
    private final long timeoutMs;

    public ModelTimeoutException(long timeoutMs, Throwable cause) {
        super("Model call timed out after " + timeoutMs + "ms.", cause);
        this.timeoutMs = timeoutMs;
    }

    public String code() { return CODE; }
    public long timeoutMs() { return timeoutMs; }
}
