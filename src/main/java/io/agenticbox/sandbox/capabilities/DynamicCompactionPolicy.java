package io.agenticbox.sandbox.capabilities;

import io.agenticbox.error.UserError;

/**
 * Threshold derived from the model context window. Mirrors {@code DynamicCompactionPolicy}:
 * the threshold is {@code floor(contextWindow * thresholdRatio)} and falls back to a fixed
 * value when the model is unknown.
 */
public final class DynamicCompactionPolicy extends CompactionPolicy {
    public static final double DEFAULT_THRESHOLD_RATIO = 0.9;
    public static final int DEFAULT_FALLBACK_THRESHOLD = 240_000;

    private final double thresholdRatio;
    private final int fallbackThreshold;

    public DynamicCompactionPolicy() {
        this(DEFAULT_THRESHOLD_RATIO, DEFAULT_FALLBACK_THRESHOLD);
    }

    public DynamicCompactionPolicy(double thresholdRatio) {
        this(thresholdRatio, DEFAULT_FALLBACK_THRESHOLD);
    }

    public DynamicCompactionPolicy(double thresholdRatio, int fallbackThreshold) {
        if (!Double.isFinite(thresholdRatio) || thresholdRatio < 0 || thresholdRatio > 1) {
            throw new UserError(
                    "DynamicCompactionPolicy.thresholdRatio must be a finite number between 0 and 1.");
        }
        this.thresholdRatio = thresholdRatio;
        this.fallbackThreshold = fallbackThreshold;
    }

    public double thresholdRatio() {
        return thresholdRatio;
    }

    public int fallbackThreshold() {
        return fallbackThreshold;
    }

    @Override
    public int compactThreshold(String model) {
        if (model == null || model.isBlank()) {
            return fallbackThreshold;
        }
        var info = CompactionModelInfo.forModel(model);
        if (info == null) {
            return fallbackThreshold;
        }
        return (int) Math.floor(info.contextWindow() * thresholdRatio);
    }
}
