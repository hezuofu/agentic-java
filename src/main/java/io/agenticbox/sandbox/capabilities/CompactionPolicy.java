package io.agenticbox.sandbox.capabilities;

/**
 * Compaction threshold policy used by the sandbox compaction capability.
 * Mirrors {@code CompactionPolicy} in sandbox/capabilities/compaction.ts.
 */
public abstract class CompactionPolicy {

    /** Threshold in tokens above which the runtime compacts the conversation. */
    public abstract int compactThreshold(String model);
}
