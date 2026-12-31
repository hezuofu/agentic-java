package io.agenticbox.runner;

/**
 * How a missing (or not-yet-loaded deferred) function tool is handled. Mirrors
 * {@code ToolNotFoundBehavior} in {@code run.ts}.
 */
public enum ToolNotFoundBehavior {

    /** Raise the error out of the run. */
    RAISE_ERROR("raise_error"),

    /** Report the error back to the model as a tool result and keep going. */
    RETURN_ERROR_TO_MODEL("return_error_to_model");

    private final String wireValue;

    ToolNotFoundBehavior(String wireValue) {
        this.wireValue = wireValue;
    }

    /** The TypeScript string literal. */
    public String wireValue() {
        return wireValue;
    }

    /** Parses a wire value, or throws when it is unknown. */
    public static ToolNotFoundBehavior fromWire(String value) {
        for (ToolNotFoundBehavior behavior : values()) {
            if (behavior.wireValue.equals(value)) {
                return behavior;
            }
        }
        throw new IllegalArgumentException("Unknown tool-not-found behavior: " + value);
    }
}
