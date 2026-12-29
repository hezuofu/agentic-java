package io.agenticbox.sandbox.events;

/** Lifecycle phase of a sandbox operation event. Mirrors TS {@code SandboxEventPhase}. */
public enum SandboxEventPhase {
    START("start"),
    END("end"),
    ERROR("error");

    private final String wireValue;

    SandboxEventPhase(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    @Override
    public String toString() {
        return wireValue;
    }
}
