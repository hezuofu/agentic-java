package io.agenticbox.error;

import java.util.Objects;

public class ModelRefusalException extends AgentsException {
    private final String refusal;

    public ModelRefusalException(String refusal) {
        this(refusal, null);
    }

    public ModelRefusalException(String refusal, Throwable cause) {
        super("Model refused to produce output: " + Objects.requireNonNull(refusal, "refusal"), cause);
        this.refusal = refusal;
    }

    public String refusal() { return refusal; }
}
