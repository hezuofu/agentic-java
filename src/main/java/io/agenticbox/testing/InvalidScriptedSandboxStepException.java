package io.agenticbox.testing;

/**
 * Raised when a scripted sandbox step is invalid, mirroring
 * {@code InvalidScriptedSandboxStepError} in {@code src/testing/scriptedSandboxSession.ts}.
 */
public final class InvalidScriptedSandboxStepException extends RuntimeException {

    /** Why a scripted sandbox step was rejected. */
    public enum Reason {
        INVALID_INPUT,
        UNKNOWN_METHOD,
        INVALID_MATCHER,
        INVALID_OUTCOME
    }

    private final Reason reason;
    private final int inputIndex;
    private final String method;

    public InvalidScriptedSandboxStepException(Reason reason, int inputIndex, String method,
                                               String message) {
        super(message);
        this.reason = reason;
        this.inputIndex = inputIndex;
        this.method = method;
    }

    public Reason reason() {
        return reason;
    }

    /** The zero-based position of the invalid step input. */
    public int inputIndex() {
        return inputIndex;
    }

    public String method() {
        return method;
    }
}
