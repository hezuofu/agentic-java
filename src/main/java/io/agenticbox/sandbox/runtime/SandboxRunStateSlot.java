package io.agenticbox.sandbox.runtime;

import io.agenticbox.state.RunState;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The sandbox slot of a run state. Mirrors {@code getSerializedSandboxState} /
 * {@code setSerializedSandboxState} in {@code sandbox/runtime/sessionState.ts}: the persisted sandbox
 * state travels inside the run state, so an interrupted run can resume its sandbox session instead of
 * starting a new container.
 *
 * <p><b>Deliberate difference:</b> the reference mutates {@code runState._sandbox} in place. The JVM
 * run state is an immutable record (its JSON form is a checkpoint payload), so
 * {@link #set(RunState, SerializedSandboxState)} returns a new state that the caller stores. Reads and
 * clears are otherwise identical: an absent slot answers empty, never a fabricated state.</p>
 */
public final class SandboxRunStateSlot {

    private SandboxRunStateSlot() {}

    /** Mirrors {@code getSerializedSandboxState}: the slot as a typed state, or empty. */
    public static Optional<SerializedSandboxState> get(RunState runState) {
        if (runState == null || runState.sandbox() == null) {
            return Optional.empty();
        }
        // Mirrors the load path, which re-sanitizes whatever the checkpoint carried: a checkpoint is
        // an external input, so credentials must be stripped again rather than trusted.
        return Optional.of(SerializedSandboxState.fromJson(runState.sandbox()).sanitize());
    }

    /** Mirrors {@code setSerializedSandboxState}: writes the state into the slot. */
    public static RunState set(RunState runState, SerializedSandboxState state) {
        if (runState == null) {
            throw new IllegalArgumentException("A run state is required to store sandbox state.");
        }
        if (state == null) {
            return clear(runState);
        }
        // Mirrors {@code #serialize}: a legacy envelope has to be resumed through the runtime before it
        // may be written into the current run state.
        state.assertUsesCurrentSessionEnvelope();
        return runState.withSandbox(new LinkedHashMap<>(state.toJson()));
    }

    /** Mirrors the reference's {@code state._sandbox = undefined}: drops the slot entirely. */
    public static RunState clear(RunState runState) {
        if (runState == null) {
            throw new IllegalArgumentException("A run state is required to clear sandbox state.");
        }
        return runState.hasSandboxState() ? runState.withSandbox(null) : runState;
    }

    /** The raw slot, as it appears in the checkpoint payload. */
    public static Optional<Map<String, Object>> rawSlot(RunState runState) {
        return runState == null || runState.sandbox() == null
                ? Optional.empty()
                : Optional.of(runState.sandbox());
    }
}
