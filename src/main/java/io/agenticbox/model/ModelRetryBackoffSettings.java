package io.agenticbox.model;

/**
 * Backoff configuration used when a retry policy requests a retry without an explicit delay.
 *
 * <p>Mirrors the TypeScript {@code ModelRetryBackoffSettings}. Defaults:
 * {@code initialDelayMs = 250}, {@code maxDelayMs = 2000}, {@code multiplier = 2},
 * {@code jitter = true}.
 *
 * <p>Fields are stored boxed so an unset field can be distinguished from an explicitly-set
 * value; the effective accessors resolve the defaults. This makes {@link #merge} faithful to
 * the TypeScript spread semantics (an override that only sets {@code multiplier} leaves the
 * inherited {@code initialDelayMs} intact).
 */
public final class ModelRetryBackoffSettings {
    public static final long DEFAULT_INITIAL_DELAY_MS = 250;
    public static final long DEFAULT_MAX_DELAY_MS = 2_000;
    public static final long DEFAULT_MULTIPLIER = 2;
    public static final boolean DEFAULT_JITTER = true;

    private final Long initialDelayMs;
    private final Long maxDelayMs;
    private final Long multiplier;
    private final Boolean jitter;

    private ModelRetryBackoffSettings(Builder b) {
        this.initialDelayMs = b.initialDelayMs;
        this.maxDelayMs = b.maxDelayMs;
        this.multiplier = b.multiplier;
        this.jitter = b.jitter;
        if (initialDelayMs() < 0) {
            throw new IllegalArgumentException("initialDelayMs must be non-negative");
        }
        if (maxDelayMs() < 0) {
            throw new IllegalArgumentException("maxDelayMs must be non-negative");
        }
        if (multiplier() <= 0) {
            throw new IllegalArgumentException("multiplier must be positive");
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static ModelRetryBackoffSettings defaults() {
        return builder().build();
    }

    public long initialDelayMs() {
        return initialDelayMs != null ? initialDelayMs : DEFAULT_INITIAL_DELAY_MS;
    }

    public long maxDelayMs() {
        return maxDelayMs != null ? maxDelayMs : DEFAULT_MAX_DELAY_MS;
    }

    public long multiplier() {
        return multiplier != null ? multiplier : DEFAULT_MULTIPLIER;
    }

    public boolean jitter() {
        return jitter != null ? jitter : DEFAULT_JITTER;
    }

    /** Merges two backoff settings; each override field wins only when explicitly set. */
    public static ModelRetryBackoffSettings merge(ModelRetryBackoffSettings inherited, ModelRetryBackoffSettings override) {
        if (inherited == null) {
            return override;
        }
        if (override == null) {
            return inherited;
        }
        return builder()
                .initialDelayMs(override.initialDelayMs != null ? override.initialDelayMs : inherited.initialDelayMs)
                .maxDelayMs(override.maxDelayMs != null ? override.maxDelayMs : inherited.maxDelayMs)
                .multiplier(override.multiplier != null ? override.multiplier : inherited.multiplier)
                .jitter(override.jitter != null ? override.jitter : inherited.jitter)
                .build();
    }

    public static final class Builder {
        private Long initialDelayMs;
        private Long maxDelayMs;
        private Long multiplier;
        private Boolean jitter;

        public Builder initialDelayMs(Long initialDelayMs) {
            this.initialDelayMs = initialDelayMs;
            return this;
        }

        public Builder initialDelayMs(long initialDelayMs) {
            this.initialDelayMs = initialDelayMs;
            return this;
        }

        public Builder maxDelayMs(Long maxDelayMs) {
            this.maxDelayMs = maxDelayMs;
            return this;
        }

        public Builder maxDelayMs(long maxDelayMs) {
            this.maxDelayMs = maxDelayMs;
            return this;
        }

        public Builder multiplier(Long multiplier) {
            this.multiplier = multiplier;
            return this;
        }

        public Builder multiplier(long multiplier) {
            this.multiplier = multiplier;
            return this;
        }

        public Builder jitter(Boolean jitter) {
            this.jitter = jitter;
            return this;
        }

        public Builder jitter(boolean jitter) {
            this.jitter = jitter;
            return this;
        }

        public ModelRetryBackoffSettings build() {
            return new ModelRetryBackoffSettings(this);
        }
    }
}
