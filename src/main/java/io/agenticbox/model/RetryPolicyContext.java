package io.agenticbox.model;

import java.util.Objects;

/**
 * The context handed to a {@link RetryPolicy} for a single failed attempt.
 *
 * <p>Mirrors the TypeScript {@code RetryPolicyContext}. {@code attempt} is 1-based;
 * {@code maxRetries} counts the retries permitted after the initial attempt. The
 * runner always supplies {@code replaySafety}, {@code responseStarted} and
 * {@code statefulRequest}; they are optional here for direct construction.
 */
public record RetryPolicyContext(
        Throwable error,
        int attempt,
        int maxRetries,
        boolean stream,
        ModelRetryAdvice providerAdvice,
        ModelRetryNormalizedError normalized,
        String previousResponseId,
        String conversationId,
        ReplaySafety replaySafety,
        Boolean responseStarted,
        boolean statefulRequest) {

    public RetryPolicyContext {
        Objects.requireNonNull(error, "error");
        if (attempt <= 0) {
            throw new IllegalArgumentException("attempt must be 1-based");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be non-negative");
        }
        Objects.requireNonNull(normalized, "normalized");
        if (replaySafety == null) {
            replaySafety = ReplaySafety.UNKNOWN;
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Throwable error;
        private int attempt = 1;
        private int maxRetries;
        private boolean stream;
        private ModelRetryAdvice providerAdvice;
        private ModelRetryNormalizedError normalized = ModelRetryNormalizedError.of(null, null, null, false, false);
        private String previousResponseId;
        private String conversationId;
        private ReplaySafety replaySafety = ReplaySafety.UNKNOWN;
        private Boolean responseStarted;
        private Boolean statefulRequest;

        public Builder error(Throwable error) {
            this.error = error;
            return this;
        }

        public Builder attempt(int attempt) {
            this.attempt = attempt;
            return this;
        }

        public Builder maxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        public Builder stream(boolean stream) {
            this.stream = stream;
            return this;
        }

        public Builder providerAdvice(ModelRetryAdvice providerAdvice) {
            this.providerAdvice = providerAdvice;
            return this;
        }

        public Builder normalized(ModelRetryNormalizedError normalized) {
            this.normalized = normalized;
            return this;
        }

        public Builder previousResponseId(String previousResponseId) {
            this.previousResponseId = previousResponseId;
            return this;
        }

        public Builder conversationId(String conversationId) {
            this.conversationId = conversationId;
            return this;
        }

        public Builder replaySafety(ReplaySafety replaySafety) {
            this.replaySafety = replaySafety == null ? ReplaySafety.UNKNOWN : replaySafety;
            return this;
        }

        public Builder responseStarted(Boolean responseStarted) {
            this.responseStarted = responseStarted;
            return this;
        }

        public Builder statefulRequest(boolean statefulRequest) {
            this.statefulRequest = statefulRequest;
            return this;
        }

        public RetryPolicyContext build() {
            boolean effectiveStateful = statefulRequest != null
                    ? statefulRequest
                    : (previousResponseId != null || conversationId != null);
            return new RetryPolicyContext(error, attempt, maxRetries, stream, providerAdvice, normalized,
                    previousResponseId, conversationId, replaySafety, responseStarted, effectiveStateful);
        }
    }
}
