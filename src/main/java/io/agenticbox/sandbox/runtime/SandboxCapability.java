package io.agenticbox.sandbox.runtime;

import java.util.List;

/**
 * A unit of sandbox capability bound to a live session. Mirrors the capability contract the TS
 * runtime clones onto a prepared agent: capabilities may rewrite the turn input and one of them may
 * be the memory capability that owns generation.
 */
public interface SandboxCapability {

    /** Rewrites the turn input for this agent. */
    <T> List<T> processContext(List<T> input);

    /** True for the memory capability, which the manager tracks so it can drive generation. */
    default boolean isMemory() {
        return false;
    }

    /**
     * The capability this adapter wraps, or {@code null} for a hand-written implementation.
     * {@link SandboxCapabilities#of} provides the adapter used by the runtime.
     */
    default io.agenticbox.sandbox.capabilities.Capability capability() {
        return null;
    }
}
