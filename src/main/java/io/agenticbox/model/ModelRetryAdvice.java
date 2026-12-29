package io.agenticbox.model;

/**
 * Provider-supplied retry guidance for a failed model request.
 *
 * <p>Mirrors the TypeScript {@code ModelRetryAdvice}. A {@code null} {@link #replaySafety()}
 * means the provider gave no replay-safety evidence (i.e. {@link ReplaySafety#UNKNOWN}).
 */
public final class ModelRetryAdvice {
    private final Boolean suggested;
    private final Long retryAfterMs;
    private final String reason;
    private final ReplaySafety replaySafety;
    private final Boolean responseStarted;
    private final ModelRetryNormalizedError normalized;

    private ModelRetryAdvice(Builder b) {
        this.suggested = b.suggested;
        this.retryAfterMs = b.retryAfterMs;
        this.reason = b.reason;
        this.replaySafety = b.replaySafety;
        this.responseStarted = b.responseStarted;
        this.normalized = b.normalized;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Boolean suggested() {
        return suggested;
    }

    public Long retryAfterMs() {
        return retryAfterMs;
    }

    public String reason() {
        return reason;
    }

    /** SAFE or UNSAFE, or {@code null} when replay safety is unknown. */
    public ReplaySafety replaySafety() {
        return replaySafety;
    }

    public Boolean responseStarted() {
        return responseStarted;
    }

    /** Provider-supplied normalized facts that override generic extraction. */
    public ModelRetryNormalizedError normalized() {
        return normalized;
    }

    public static final class Builder {
        private Boolean suggested;
        private Long retryAfterMs;
        private String reason;
        private ReplaySafety replaySafety;
        private Boolean responseStarted;
        private ModelRetryNormalizedError normalized;

        public Builder suggested(Boolean suggested) {
            this.suggested = suggested;
            return this;
        }

        public Builder retryAfterMs(Long retryAfterMs) {
            this.retryAfterMs = retryAfterMs;
            return this;
        }

        public Builder reason(String reason) {
            this.reason = reason;
            return this;
        }

        public Builder replaySafety(ReplaySafety replaySafety) {
            this.replaySafety = replaySafety;
            return this;
        }

        public Builder responseStarted(Boolean responseStarted) {
            this.responseStarted = responseStarted;
            return this;
        }

        public Builder normalized(ModelRetryNormalizedError normalized) {
            this.normalized = normalized;
            return this;
        }

        public ModelRetryAdvice build() {
            return new ModelRetryAdvice(this);
        }
    }
}
