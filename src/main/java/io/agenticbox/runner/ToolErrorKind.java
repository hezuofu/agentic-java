package io.agenticbox.runner;

/**
 * The category of a tool error shown to the tool-error formatter. Mirrors
 * {@code ToolErrorKind} in {@code run.ts}.
 */
public enum ToolErrorKind {

    /** The call was rejected by an approval decision. */
    APPROVAL_REJECTED("approval_rejected"),

    /** The function tool is missing or was not loaded. */
    TOOL_NOT_FOUND("tool_not_found");

    private final String wireValue;

    ToolErrorKind(String wireValue) {
        this.wireValue = wireValue;
    }

    /** The TypeScript string literal. */
    public String wireValue() {
        return wireValue;
    }

    /** Parses a wire value, or throws when it is unknown. */
    public static ToolErrorKind fromWire(String value) {
        for (ToolErrorKind kind : values()) {
            if (kind.wireValue.equals(value)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("Unknown tool error kind: " + value);
    }
}
