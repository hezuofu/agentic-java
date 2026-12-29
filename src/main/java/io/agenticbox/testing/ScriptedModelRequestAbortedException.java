package io.agenticbox.testing;

/**
 * Raised when a scripted model request is aborted, mirroring
 * {@code ScriptedModelRequestAbortedError} in {@code src/testing/scriptedModel.ts}. The
 * TypeScript error uses {@code name = 'AbortError'}; the Java equivalent extends
 * {@link RuntimeException} and stays distinguishable from the runtime's plain
 * {@link java.util.concurrent.CancellationException}.
 */
public final class ScriptedModelRequestAbortedException extends RuntimeException {
    private final Integer callIndex;

    public ScriptedModelRequestAbortedException() {
        this(null);
    }

    public ScriptedModelRequestAbortedException(Integer callIndex) {
        super("Scripted model request was aborted.");
        this.callIndex = callIndex;
    }

    /** The zero-based position of the aborted call, when known. */
    public Integer callIndex() {
        return callIndex;
    }
}
