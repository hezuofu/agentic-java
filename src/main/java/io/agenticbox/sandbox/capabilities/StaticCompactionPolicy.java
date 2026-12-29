package io.agenticbox.sandbox.capabilities;

/** Fixed compaction threshold. Mirrors {@code StaticCompactionPolicy}. */
public final class StaticCompactionPolicy extends CompactionPolicy {
    public static final int DEFAULT_THRESHOLD = 240_000;

    private final int threshold;

    public StaticCompactionPolicy() {
        this(DEFAULT_THRESHOLD);
    }

    public StaticCompactionPolicy(int threshold) {
        this.threshold = threshold;
    }

    public int threshold() {
        return threshold;
    }

    @Override
    public int compactThreshold(String model) {
        return threshold;
    }
}
