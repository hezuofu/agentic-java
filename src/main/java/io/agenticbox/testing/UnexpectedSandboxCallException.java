package io.agenticbox.testing;

/**
 * Raised when a scripted sandbox session receives a call that does not match the next step,
 * mirroring {@code UnexpectedSandboxCallError}.
 */
public final class UnexpectedSandboxCallException extends RuntimeException {

    private final int callIndex;
    private final String actualMethod;
    private final String expectedMethod;
    private final int remainingSteps;

    public UnexpectedSandboxCallException(int callIndex, String actualMethod, String expectedMethod,
                                          int remainingSteps) {
        super("Scripted sandbox session received unexpected " + actualMethod + " call #"
                + (callIndex + 1)
                + (expectedMethod == null ? "; no scripted steps remain" : "; expected " + expectedMethod)
                + ".");
        this.callIndex = callIndex;
        this.actualMethod = actualMethod;
        this.expectedMethod = expectedMethod;
        this.remainingSteps = remainingSteps;
    }

    /** The zero-based position of the call in the recorded calls. */
    public int callIndex() {
        return callIndex;
    }

    public String actualMethod() {
        return actualMethod;
    }

    public String expectedMethod() {
        return expectedMethod;
    }

    public int remainingSteps() {
        return remainingSteps;
    }
}
