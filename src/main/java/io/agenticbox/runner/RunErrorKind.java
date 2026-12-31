package io.agenticbox.runner;

/**
 * The error kinds a run can hand to a handler, mirroring {@code RunErrorKind} in
 * {@code src/runner/errorHandlers.ts}.
 */
public enum RunErrorKind {
    /** {@code MaxTurnsExceededException}: the run hit its turn budget. */
    MAX_TURNS("maxTurns"),
    /** {@code ModelRefusalException}: the model refused to answer. */
    MODEL_REFUSAL("modelRefusal"),
    /** {@code ModelBehaviorException}: the final output failed validation. */
    INVALID_FINAL_OUTPUT("invalidFinalOutput");

    private final String wireValue;

    RunErrorKind(String wireValue) {
        this.wireValue = wireValue;
    }

    /** The TypeScript string form. */
    public String wireValue() {
        return wireValue;
    }

    /** Parses the TypeScript string form, or {@code null} when unknown. */
    public static RunErrorKind fromWire(String value) {
        if (value == null) {
            return null;
        }
        for (RunErrorKind kind : values()) {
            if (kind.wireValue.equals(value)) {
                return kind;
            }
        }
        return null;
    }
}
