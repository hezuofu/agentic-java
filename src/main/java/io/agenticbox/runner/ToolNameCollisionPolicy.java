package io.agenticbox.runner;

import io.agenticbox.error.UserError;

/**
 * What a run does when two tools end up with the same name. Mirrors
 * {@code ToolNameCollisionPolicy} and {@code validateToolNameCollisionPolicy}.
 */
public enum ToolNameCollisionPolicy {
    WARN("warn"),
    ERROR("error");

    private final String wireValue;

    ToolNameCollisionPolicy(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    /** The default policy, {@code warn}. */
    public static final ToolNameCollisionPolicy DEFAULT = WARN;

    /**
     * Resolves an optional policy, defaulting to {@link #WARN} and rejecting anything else.
     * Mirrors {@code validateToolNameCollisionPolicy}.
     */
    public static ToolNameCollisionPolicy validate(String policy) {
        if (policy == null) {
            return WARN;
        }
        for (ToolNameCollisionPolicy candidate : values()) {
            if (candidate.wireValue.equals(policy)) {
                return candidate;
            }
        }
        throw new UserError("toolNameCollisionPolicy must be either \"warn\" or \"error\".");
    }

    @Override
    public String toString() {
        return wireValue;
    }
}
