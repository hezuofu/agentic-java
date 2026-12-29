package io.agenticbox.error;

import java.util.Objects;

/** Base class for exceptions raised by the agent runtime. */
public abstract class AgentsException extends RuntimeException {
    protected AgentsException(String message) {
        super(Objects.requireNonNull(message, "message"));
    }

    protected AgentsException(String message, Throwable cause) {
        super(Objects.requireNonNull(message, "message"), cause);
    }
}
