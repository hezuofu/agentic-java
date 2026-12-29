package io.agenticbox.sandbox.memory;

import io.agenticbox.error.UserError;

/**
 * What phase one produces for a single rollout. Mirrors the {@code RolloutExtractionArtifacts}
 * schema in {@code memory/generation.ts}.
 */
public record MemoryRolloutArtifacts(String rolloutSummary, String rolloutSlug, String rawMemory) {

    /**
     * Rejects partially empty artifacts, matching TS {@code validateRolloutArtifacts}: all three empty
     * means "nothing worth keeping" and returns false; some empty means the agent misbehaved and fails.
     */
    public boolean validate() {
        boolean hasSummary = rolloutSummary != null && !rolloutSummary.isBlank();
        boolean hasSlug = rolloutSlug != null && !rolloutSlug.isBlank();
        boolean hasRawMemory = rawMemory != null && !rawMemory.isBlank();
        if (!hasSummary && !hasSlug && !hasRawMemory) {
            return false;
        }
        if (!hasSummary || !hasSlug || !hasRawMemory) {
            throw new UserError("Phase 1 returned partially-empty memory artifacts.");
        }
        return true;
    }
}
