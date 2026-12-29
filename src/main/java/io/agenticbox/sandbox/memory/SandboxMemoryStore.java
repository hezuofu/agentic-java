package io.agenticbox.sandbox.memory;

/**
 * Reads a rollout transcript and persists phase-one artifacts. Kept as an interface so the generation
 * manager's queue semantics can be tested without a live sandbox, and so the storage layer can land
 * separately from the scheduling logic.
 */
public interface SandboxMemoryStore {

    /** Returns the transcript text for a rollout, or null when it is missing. */
    String readTranscript(SandboxMemoryLayout layout, String rolloutId);

    /** Persists the raw memory and rollout summary files for a rollout. */
    void writeArtifacts(SandboxMemoryLayout layout, String rolloutId, MemoryRolloutArtifacts artifacts);

    /** Rebuilds raw memories and writes the consolidation selection. */
    void consolidate(SandboxMemoryLayout layout, int maxRawMemories);
}
