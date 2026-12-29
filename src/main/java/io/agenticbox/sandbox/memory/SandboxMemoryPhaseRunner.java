package io.agenticbox.sandbox.memory;

/**
 * Runs the two generation phases. Separate from the manager so the model/agent wiring stays out of
 * the queue logic, and so tests can drive phase failures directly.
 */
public interface SandboxMemoryPhaseRunner {

    /** Phase one: extract artifacts for one rollout transcript. */
    MemoryRolloutArtifacts extract(String rolloutId, String transcript, SandboxMemoryGenerateConfig config);

    /** Phase two: consolidate raw memories. */
    void consolidate(SandboxMemoryLayout layout, SandboxMemoryGenerateConfig config);
}
