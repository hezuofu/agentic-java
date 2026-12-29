package io.agenticbox.model;

/**
 * The decision of a {@link RetryPolicy} for a single failed attempt.
 *
 * <p>Supports both the boolean form ({@link #yes()} / {@link #no()}) and the object form
 * ({@link #builder()}) with optional {@code delayMs}, {@code reason} and
 * {@code approveUnsafeReplay}, mirroring the TypeScript {@code RetryDecision}.
 *
 * <p>The class also carries three internal markers that replicate the TypeScript
 * non-enumerable veto/approval symbols: a hard veto, a delegable replay veto and a
 * replay-safe approval. These are used by the built-in policy combinators and are
 * intentionally package-visible so user-defined policies cannot (accidentally) forge them.
 */
public final class RetryDecision {
    private final boolean retry;
    private final Long delayMs;
    private final String reason;
    private final Boolean approveUnsafeReplay;
    private final boolean hardVeto;
    private final boolean delegableReplayVeto;
    private final boolean replaySafeApproval;

    private RetryDecision(boolean retry, Long delayMs, String reason, Boolean approveUnsafeReplay,
                          boolean hardVeto, boolean delegableReplayVeto, boolean replaySafeApproval) {
        this.retry = retry;
        this.delayMs = delayMs;
        this.reason = reason;
        this.approveUnsafeReplay = approveUnsafeReplay;
        this.hardVeto = hardVeto;
        this.delegableReplayVeto = delegableReplayVeto;
        this.replaySafeApproval = replaySafeApproval;
    }

    public static RetryDecision yes() {
        return new RetryDecision(true, null, null, null, false, false, false);
    }

    public static RetryDecision no() {
        return new RetryDecision(false, null, null, null, false, false, false);
    }

    public static RetryDecision of(boolean retry) {
        return retry ? yes() : no();
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean retry() {
        return retry;
    }

    public Long delayMs() {
        return delayMs;
    }

    public String reason() {
        return reason;
    }

    public Boolean approveUnsafeReplay() {
        return approveUnsafeReplay;
    }

    // ---------------------------------------------------------------------
    // Fluent copies (public)
    // ---------------------------------------------------------------------

    public RetryDecision withDelayMs(Long delayMs) {
        return new RetryDecision(retry, delayMs, reason, approveUnsafeReplay, hardVeto, delegableReplayVeto, replaySafeApproval);
    }

    public RetryDecision withReason(String reason) {
        return new RetryDecision(retry, delayMs, reason, approveUnsafeReplay, hardVeto, delegableReplayVeto, replaySafeApproval);
    }

    public RetryDecision withApproveUnsafeReplay(boolean approve) {
        return new RetryDecision(retry, delayMs, reason, approve, hardVeto, delegableReplayVeto, replaySafeApproval);
    }

    // ---------------------------------------------------------------------
    // Internal markers (package-private)
    // ---------------------------------------------------------------------

    boolean isHardVeto() {
        return hardVeto;
    }

    boolean isDelegableReplayVeto() {
        return delegableReplayVeto;
    }

    boolean isReplaySafeApproval() {
        return replaySafeApproval;
    }

    RetryDecision asHardVeto() {
        return new RetryDecision(retry, delayMs, reason, approveUnsafeReplay, true, false, false);
    }

    RetryDecision asDelegableReplayVeto() {
        return new RetryDecision(retry, delayMs, reason, approveUnsafeReplay, true, true, false);
    }

    RetryDecision asReplaySafeApproval() {
        return new RetryDecision(retry, delayMs, reason, approveUnsafeReplay, hardVeto, delegableReplayVeto, true);
    }

    @Override
    public String toString() {
        return "RetryDecision{retry=" + retry + ", delayMs=" + delayMs + ", reason=" + reason
                + ", approveUnsafeReplay=" + approveUnsafeReplay + "}";
    }

    public static final class Builder {
        private boolean retry;
        private Long delayMs;
        private String reason;
        private Boolean approveUnsafeReplay;
        private boolean hardVeto;
        private boolean delegableReplayVeto;
        private boolean replaySafeApproval;

        public Builder retry(boolean retry) {
            this.retry = retry;
            return this;
        }

        public Builder delayMs(Long delayMs) {
            this.delayMs = delayMs;
            return this;
        }

        public Builder reason(String reason) {
            this.reason = reason;
            return this;
        }

        public Builder approveUnsafeReplay(Boolean approveUnsafeReplay) {
            this.approveUnsafeReplay = approveUnsafeReplay;
            return this;
        }

        Builder hardVeto(boolean hardVeto) {
            this.hardVeto = hardVeto;
            return this;
        }

        Builder delegableReplayVeto(boolean delegableReplayVeto) {
            this.delegableReplayVeto = delegableReplayVeto;
            return this;
        }

        Builder replaySafeApproval(boolean replaySafeApproval) {
            this.replaySafeApproval = replaySafeApproval;
            return this;
        }

        public RetryDecision build() {
            return new RetryDecision(retry, delayMs, reason, approveUnsafeReplay,
                    hardVeto, delegableReplayVeto, replaySafeApproval);
        }
    }
}
