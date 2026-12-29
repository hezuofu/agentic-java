package io.agenticbox.testing;

/** Raised when a step matcher rejects the recorded call, mirroring {@code SandboxCallMatcherError}. */
public final class SandboxCallMatcherException extends RuntimeException {

    private final int callIndex;
    private final String method;

    public SandboxCallMatcherException(int callIndex, String method) {
        super("Scripted sandbox session matcher rejected " + method + " call #" + (callIndex + 1) + ".");
        this.callIndex = callIndex;
        this.method = method;
    }

    /** The zero-based position of the call in the recorded calls. */
    public int callIndex() {
        return callIndex;
    }

    public String method() {
        return method;
    }
}
