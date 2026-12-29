package io.agenticbox.testing;

/**
 * Raised when a scripted model receives a call with no remaining scripted steps, mirroring
 * {@code UnexpectedModelCallError} in {@code src/testing/scriptedModel.ts}.
 */
public final class UnexpectedModelCallException extends RuntimeException {
    private final int callIndex;
    private final boolean streamed;

    public UnexpectedModelCallException(int callIndex, boolean streamed) {
        super("ScriptedModel received unexpected " + (streamed ? "streaming" : "non-streaming")
                + " call #" + displayIndex(callIndex) + "; no scripted steps remain.");
        this.callIndex = callIndex;
        this.streamed = streamed;
    }

    /** The zero-based position of the call in {@code ScriptedModel.calls}. */
    public int callIndex() {
        return callIndex;
    }

    /** Whether the runner requested a streamed response. */
    public boolean streamed() {
        return streamed;
    }

    private static int displayIndex(int index) {
        return index + 1;
    }
}
