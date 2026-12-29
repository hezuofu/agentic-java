package io.agenticbox.testing;

/**
 * Raised when a scripted-model input is invalid, mirroring {@code InvalidScriptedModelStepError}
 * in {@code src/testing/scriptedModel.ts}.
 */
public final class InvalidScriptedModelStepException extends RuntimeException {

    /** The reason a scripted-model step was rejected. */
    public enum Reason {
        INVALID_INPUT,
        UNKNOWN_STEP_TYPE,
        MISSING_RESPONSE,
        INVALID_RESPONSE,
        MISSING_ERROR,
        MISSING_RESPONDER,
        INVALID_STREAM,
        INCOMPATIBLE_CALL
    }

    private final Reason reason;
    private final Integer inputIndex;
    private final Integer callIndex;
    private final String stepType;

    public InvalidScriptedModelStepException(Reason reason, String message,
                                             Integer inputIndex, Integer callIndex, String stepType) {
        super(message);
        this.reason = reason;
        this.inputIndex = inputIndex;
        this.callIndex = callIndex;
        this.stepType = stepType;
    }

    public Reason reason() {
        return reason;
    }

    /** The zero-based position of an invalid constructor or {@code enqueue()} input. */
    public Integer inputIndex() {
        return inputIndex;
    }

    /** The zero-based position of a call in {@code ScriptedModel.calls}. */
    public Integer callIndex() {
        return callIndex;
    }

    public String stepType() {
        return stepType;
    }
}
