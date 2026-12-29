package io.agenticbox.testing;

/**
 * Raised when {@code assertComplete()} finds unconsumed scripted steps, mirroring
 * {@code UnconsumedModelStepsError} in {@code src/testing/scriptedModel.ts}.
 */
public final class UnconsumedModelStepsException extends RuntimeException {
    private final int remainingSteps;

    public UnconsumedModelStepsException(int remainingSteps) {
        super("ScriptedModel has " + remainingSteps + " unconsumed scripted step"
                + (remainingSteps == 1 ? "" : "s") + ".");
        this.remainingSteps = remainingSteps;
    }

    /** The number of scripted steps that were not consumed. */
    public int remainingSteps() {
        return remainingSteps;
    }
}
