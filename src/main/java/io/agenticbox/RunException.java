package io.agenticbox;

import io.agenticbox.error.AgentsException;

public class RunException extends AgentsException {
    public enum Kind { MAX_TURNS, MODEL, PROTOCOL, TOOL, SCHEMA, GUARDRAIL, CHECKPOINT, SESSION_CONFLICT }
    private final Kind kind;

    public RunException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public RunException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() { return kind; }
}
