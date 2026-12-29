package io.agenticbox.testing;

import java.util.List;

/**
 * Raised by {@code assertComplete()} when scripted steps remain, mirroring
 * {@code UnconsumedSandboxStepsError}.
 */
public final class UnconsumedSandboxStepsException extends RuntimeException {

    private final int remainingSteps;
    private final List<String> pendingMethods;

    public UnconsumedSandboxStepsException(List<String> pendingMethods) {
        super("Scripted sandbox session has " + pendingMethods.size() + " unconsumed step"
                + (pendingMethods.size() == 1 ? "" : "s") + ": " + String.join(", ", pendingMethods) + ".");
        this.remainingSteps = pendingMethods.size();
        this.pendingMethods = List.copyOf(pendingMethods);
    }

    public int remainingSteps() {
        return remainingSteps;
    }

    public List<String> pendingMethods() {
        return pendingMethods;
    }
}
