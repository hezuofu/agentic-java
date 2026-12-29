package io.agenticbox.tools.hosted;

/**
 * Controls whether a Responses API tool can be called directly by the model or
 * from a Programmatic Tool Calling program, mirroring {@code ToolAllowedCaller}
 * in src/utils/toolCallers.ts.
 */
public enum ToolAllowedCaller {
    DIRECT("direct"),
    PROGRAMMATIC("programmatic");

    private final String wire;

    ToolAllowedCaller(String wire) {
        this.wire = wire;
    }

    public String wireValue() {
        return wire;
    }

    public static ToolAllowedCaller fromWire(String value) {
        for (ToolAllowedCaller caller : values()) {
            if (caller.wire.equals(value)) {
                return caller;
            }
        }
        throw new IllegalArgumentException("Unsupported caller '" + value + "'");
    }
}
