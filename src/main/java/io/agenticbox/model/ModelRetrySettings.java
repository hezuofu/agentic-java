package io.agenticbox.model;

/**
 * Runtime-only retry configuration for a model request.
 *
 * <p>Mirrors the TypeScript {@code ModelRetrySettings}. {@code maxRetries} counts the
 * retries allowed after the initial attempt. Retries are opt-in: no retry occurs unless
 * {@code policy} returns a retry decision. The policy is a runtime-only callback and is
 * intentionally not serialized into persisted run state.
 */
public final class ModelRetrySettings {
    private final Integer maxRetries;
    private final ModelRetryBackoffSettings backoff;
    private final RetryPolicy policy;

    private ModelRetrySettings(Builder b) {
        this.maxRetries = b.maxRetries;
        this.backoff = b.backoff != null ? b.backoff : ModelRetryBackoffSettings.defaults();
        this.policy = b.policy;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static ModelRetrySettings defaults() {
        return builder().build();
    }

    public Integer maxRetries() {
        return maxRetries;
    }

    public ModelRetryBackoffSettings backoff() {
        return backoff;
    }

    public RetryPolicy policy() {
        return policy;
    }

    /** Merges two retry settings; each override field wins when present, including nested backoff. */
    public static ModelRetrySettings merge(ModelRetrySettings inherited, ModelRetrySettings override) {
        if (inherited == null) {
            return override;
        }
        if (override == null) {
            return inherited;
        }
        return builder()
                .maxRetries(override.maxRetries != null ? override.maxRetries : inherited.maxRetries)
                .backoff(ModelRetryBackoffSettings.merge(inherited.backoff, override.backoff))
                .policy(override.policy != null ? override.policy : inherited.policy)
                .build();
    }

    public static final class Builder {
        private Integer maxRetries;
        private ModelRetryBackoffSettings backoff;
        private RetryPolicy policy;

        public Builder maxRetries(Integer maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        public Builder backoff(ModelRetryBackoffSettings backoff) {
            this.backoff = backoff;
            return this;
        }

        public Builder policy(RetryPolicy policy) {
            this.policy = policy;
            return this;
        }

        public ModelRetrySettings build() {
            return new ModelRetrySettings(this);
        }
    }
}
