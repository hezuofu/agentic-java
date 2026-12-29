package io.agenticbox.model;

import io.agenticbox.Cancellation;
import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import java.util.function.LongConsumer;

/**
 * Executes a synchronous attempt with opt-in retries, replay-safety guardrails and
 * exponential backoff.
 *
 * <p>Mirrors the non-streaming behavior of the TypeScript runner's
 * {@code getResponseWithRetry} / {@code evaluateRetry}. Key guarantees:
 * <ul>
 *   <li>No retry when no policy is configured, or when {@code attempt &gt; maxRetries}.</li>
 *   <li>Aborts (signal cancellation or abort-like errors) are absolute vetoes.</li>
 *   <li>Any emitted stream event (visible or raw {@code model}) is an absolute veto.</li>
 *   <li>Unsafe provider replay (streaming unsafe, or unsafe on a stateful/replay-sensitive
 *       request) requires {@code approveUnsafeReplay} approval.</li>
 *   <li>Delay resolution order: policy {@code delayMs} → {@code retryAfterMs} → exponential
 *       backoff.</li>
 * </ul>
 *
 * <p>The default delay waiter sleeps via {@link Thread#sleep(long)}. Tests may inject a no-op
 * {@link LongConsumer} (or a jitter {@link Random}) to avoid real sleeps.
 */
public final class ModelRetry {

    private final int maxRetries;
    private final RetryPolicy policy;
    private final ModelRetryBackoffSettings backoff;
    private final boolean stream;
    private final boolean emittedVisibleEvent;
    private final boolean emittedRawModelEvent;
    private final java.util.function.BooleanSupplier visibleEventSupplier;
    private final java.util.function.BooleanSupplier rawModelEventSupplier;
    private final boolean allowUnsafeStreamReplayApproval;
    private final Cancellation signal;
    private final ModelRetryAdvice providerAdvice;
    private final Function<Throwable, ModelRetryAdvice> providerAdviceFn;
    private final java.util.function.BiFunction<Throwable, Integer, ModelRetryAdvice> providerAdviceForAttempt;
    private final boolean replaySensitive;
    private final String previousResponseId;
    private final String conversationId;
    private final LongConsumer delayWaiter;
    private final Random jitterRandom;
    private final java.util.function.Consumer<Exception> attemptFailureListener;

    private ModelRetry(Builder b) {
        this.maxRetries = b.maxRetries;
        this.policy = b.policy;
        this.backoff = b.backoff != null ? b.backoff : ModelRetryBackoffSettings.defaults();
        this.stream = b.stream;
        this.emittedVisibleEvent = b.emittedVisibleEvent;
        this.emittedRawModelEvent = b.emittedRawModelEvent;
        this.visibleEventSupplier = b.visibleEventSupplier;
        this.rawModelEventSupplier = b.rawModelEventSupplier;
        this.allowUnsafeStreamReplayApproval = b.allowUnsafeStreamReplayApproval;
        this.signal = b.signal;
        this.providerAdvice = b.providerAdvice;
        this.providerAdviceFn = b.providerAdviceFn;
        this.providerAdviceForAttempt = b.providerAdviceForAttempt;
        this.replaySensitive = b.replaySensitive;
        this.previousResponseId = b.previousResponseId;
        this.conversationId = b.conversationId;
        this.delayWaiter = b.delayWaiter != null ? b.delayWaiter : ModelRetry::threadSleep;
        this.jitterRandom = b.jitterRandom != null ? b.jitterRandom : new Random();
        this.attemptFailureListener = b.attemptFailureListener;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Runs the attempt once, retrying on failure according to the configured policy,
     * backoff and safety vetoes.
     *
     * @throws Exception the last attempt's error when no retry is permitted
     */
    public <T> T execute(Attempt<T> attempt) throws Exception {
        int attemptNumber = 1;
        while (true) {
            try {
                return attempt.run();
            } catch (Exception error) {
                if (attemptFailureListener != null) attemptFailureListener.accept(error);
                ModelRetryAdvice advice = resolveAdvice(error, attemptNumber);
                ModelRetryNormalizedError normalized = normalizeRetryError(error, advice);
                ReplaySafety replaySafety = createReplaySafety(advice);
                boolean statefulRequest = statefulRequest();
                RetryPolicyContext context = RetryPolicyContext.builder()
                        .error(error)
                        .attempt(attemptNumber)
                        .maxRetries(maxRetries)
                        .stream(stream)
                        .providerAdvice(advice)
                        .normalized(normalized)
                        .previousResponseId(previousResponseId)
                        .conversationId(conversationId)
                        .replaySafety(replaySafety)
                        .responseStarted(advice == null ? null : advice.responseStarted())
                        .statefulRequest(statefulRequest)
                        .build();

                RetryDecision decision = evaluateRetry(context, advice, replaySafety);
                if (!decision.retry()) {
                    throw error;
                }
                long delayMs = resolveDelayMs(decision, normalized, attemptNumber);
                waitForRetryDelay(delayMs);
                attemptNumber += 1;
            }
        }
    }

    private RetryDecision evaluateRetry(RetryPolicyContext context, ModelRetryAdvice advice, ReplaySafety replaySafety) {
        if (context.attempt() > context.maxRetries()) {
            return RetryDecision.no();
        }

        ModelRetryNormalizedError normalized = context.normalized();
        boolean visibleEvent = emittedVisibleEvent
                || (visibleEventSupplier != null && visibleEventSupplier.getAsBoolean());
        boolean rawModelEvent = emittedRawModelEvent
                || (rawModelEventSupplier != null && rawModelEventSupplier.getAsBoolean());
        boolean unsafeStreamingVeto = stream && replaySafety == ReplaySafety.UNSAFE && !allowUnsafeStreamReplayApproval;
        if (normalized.isAbort() || visibleEvent || rawModelEvent || unsafeStreamingVeto) {
            return RetryDecision.no().withReason(advice == null ? null : advice.reason());
        }

        if (policy == null) {
            return RetryDecision.no();
        }

        RetryDecision decision = policy.evaluate(context);
        if (!decision.retry()) {
            return decision;
        }

        boolean providerMarksReplaySafe = replaySafety == ReplaySafety.SAFE;
        boolean providerMarksReplayUnsafe = replaySafety == ReplaySafety.UNSAFE;
        boolean replaySensitiveRequest = replaySensitive || context.statefulRequest();
        if (replaySensitiveRequest && !(decision.isReplaySafeApproval() || providerMarksReplaySafe
                || (Boolean.TRUE.equals(decision.approveUnsafeReplay()) && providerMarksReplayUnsafe))) {
            return RetryDecision.no().withReason(fallbackReason(decision, advice));
        }
        if (providerMarksReplayUnsafe
                && !(decision.isReplaySafeApproval() || Boolean.TRUE.equals(decision.approveUnsafeReplay()))) {
            return RetryDecision.no().withReason(fallbackReason(decision, advice));
        }

        return RetryDecision.builder()
                .retry(true)
                .delayMs(resolveDelayMs(decision, normalized, context.attempt()))
                .reason(fallbackReason(decision, advice))
                .approveUnsafeReplay(decision.approveUnsafeReplay())
                .build();
    }

    private ModelRetryNormalizedError normalizeRetryError(Exception error, ModelRetryAdvice advice) {
        ModelRetryNormalizedError normalized = ModelRetryNormalizedError.extract(error);
        if (advice != null && advice.retryAfterMs() != null) {
            normalized = new ModelRetryNormalizedError(normalized.statusCode(), advice.retryAfterMs(),
                    normalized.errorCode(), normalized.isNetworkError(), normalized.isAbort());
        }
        ModelRetryNormalizedError providerNormalized = advice == null ? null : advice.normalized();
        if (providerNormalized != null) {
            normalized = new ModelRetryNormalizedError(
                    providerNormalized.statusCode() != null ? providerNormalized.statusCode() : normalized.statusCode(),
                    providerNormalized.retryAfterMs() != null ? providerNormalized.retryAfterMs() : normalized.retryAfterMs(),
                    providerNormalized.errorCode() != null ? providerNormalized.errorCode() : normalized.errorCode(),
                    providerNormalized.isNetworkError() ? providerNormalized.isNetworkError() : normalized.isNetworkError(),
                    normalized.isAbort() || providerNormalized.isAbort());
        }
        normalized = normalized.withAbortSignal(isAborted());
        return normalized;
    }

    private long resolveDelayMs(RetryDecision decision, ModelRetryNormalizedError normalized, int attempt) {
        if (decision.delayMs() != null) {
            return decision.delayMs();
        }
        if (normalized.retryAfterMs() != null) {
            return normalized.retryAfterMs();
        }
        return defaultDelayMs(attempt, backoff);
    }

    private long defaultDelayMs(int attempt, ModelRetryBackoffSettings backoff) {
        long initialDelayMs = backoff.initialDelayMs();
        long maxDelayMs = backoff.maxDelayMs();
        long multiplier = backoff.multiplier();
        boolean jitter = backoff.jitter();
        int exponent = Math.max(0, attempt - 1);
        double scaled = initialDelayMs * Math.pow(multiplier, exponent);
        long capped = (long) Math.min(scaled, (double) maxDelayMs);
        if (!jitter) {
            return capped;
        }
        return Math.round(capped * (0.875 + jitterRandom.nextDouble() * 0.25));
    }

    private void waitForRetryDelay(long delayMs) {
        if (delayMs <= 0) {
            if (isAborted()) {
                throw new CancellationException("Agent run cancelled");
            }
            return;
        }
        delayWaiter.accept(delayMs);
        if (isAborted()) {
            throw new CancellationException("Agent run cancelled");
        }
    }

    private ModelRetryAdvice resolveAdvice(Exception error, int attempt) {
        if (providerAdvice != null) {
            return providerAdvice;
        }
        if (providerAdviceFn != null) {
            return providerAdviceFn.apply(error);
        }
        if (providerAdviceForAttempt != null) {
            return providerAdviceForAttempt.apply(error, attempt);
        }
        return null;
    }

    private static ReplaySafety createReplaySafety(ModelRetryAdvice advice) {
        if (advice == null || advice.replaySafety() == null) {
            return ReplaySafety.UNKNOWN;
        }
        return advice.replaySafety();
    }

    private boolean statefulRequest() {
        return (previousResponseId != null && !previousResponseId.isBlank())
                || (conversationId != null && !conversationId.isBlank());
    }

    private boolean isAborted() {
        if (signal == null) {
            return false;
        }
        try {
            signal.check();
            return false;
        } catch (CancellationException e) {
            return true;
        }
    }

    private static String fallbackReason(RetryDecision decision, ModelRetryAdvice advice) {
        if (decision.reason() != null) {
            return decision.reason();
        }
        return advice == null ? null : advice.reason();
    }

    private static void threadSleep(long delayMs) {
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Agent run cancelled");
        }
    }

    public static final class Builder {
        private int maxRetries;
        private RetryPolicy policy;
        private ModelRetryBackoffSettings backoff;
        private boolean stream;
        private boolean emittedVisibleEvent;
        private boolean emittedRawModelEvent;
        private java.util.function.BooleanSupplier visibleEventSupplier;
        private java.util.function.BooleanSupplier rawModelEventSupplier;
        private boolean allowUnsafeStreamReplayApproval;
        private Cancellation signal;
        private ModelRetryAdvice providerAdvice;
        private Function<Throwable, ModelRetryAdvice> providerAdviceFn;
        private java.util.function.BiFunction<Throwable, Integer, ModelRetryAdvice> providerAdviceForAttempt;
        private boolean replaySensitive;
        private String previousResponseId;
        private String conversationId;
        private LongConsumer delayWaiter;
        private Random jitterRandom;
        private java.util.function.Consumer<Exception> attemptFailureListener;

        /** Number of retries allowed after the initial attempt. Default 0. */
        public Builder maxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        /** The retry policy; no retries occur when absent. */
        public Builder policy(RetryPolicy policy) {
            this.policy = policy;
            return this;
        }

        public Builder backoff(ModelRetryBackoffSettings backoff) {
            this.backoff = backoff;
            return this;
        }

        public Builder stream(boolean stream) {
            this.stream = stream;
            return this;
        }

        /** Whether any visible stream event was emitted before the failure. */
        public Builder emittedVisibleEvent(boolean emittedVisibleEvent) {
            this.emittedVisibleEvent = emittedVisibleEvent;
            return this;
        }

        /** Whether any raw {@code model} stream event was emitted before the failure. */
        public Builder emittedRawModelEvent(boolean emittedRawModelEvent) {
            this.emittedRawModelEvent = emittedRawModelEvent;
            return this;
        }

        /** Convenience: marks both visible and raw events as emitted. */
        public Builder emittedEvent(boolean emittedEvent) {
            this.emittedVisibleEvent = emittedEvent;
            this.emittedRawModelEvent = emittedEvent;
            return this;
        }

        /** Per-attempt evidence read when a failure is evaluated. */
        public Builder visibleEventSupplier(java.util.function.BooleanSupplier supplier) {
            this.visibleEventSupplier = supplier;
            return this;
        }

        /** Per-attempt raw model-event evidence read when a failure is evaluated. */
        public Builder rawModelEventSupplier(java.util.function.BooleanSupplier supplier) {
            this.rawModelEventSupplier = supplier;
            return this;
        }

        /** Allow an explicit {@code approveUnsafeReplay} to override an unsafe streaming veto. */
        public Builder allowUnsafeStreamReplayApproval(boolean allowUnsafeStreamReplayApproval) {
            this.allowUnsafeStreamReplayApproval = allowUnsafeStreamReplayApproval;
            return this;
        }

        public Builder signal(Cancellation signal) {
            this.signal = signal;
            return this;
        }

        /** Static provider advice applied to every failed attempt. */
        public Builder providerAdvice(ModelRetryAdvice providerAdvice) {
            this.providerAdvice = providerAdvice;
            return this;
        }

        /** Optional advice function computed from the thrown error of each failed attempt. */
        public Builder providerAdvice(Function<Throwable, ModelRetryAdvice> providerAdviceFn) {
            this.providerAdviceFn = providerAdviceFn;
            return this;
        }

        /** Provider advice that also receives the 1-based failed-attempt number. */
        public Builder providerAdviceForAttempt(
                java.util.function.BiFunction<Throwable, Integer, ModelRetryAdvice> providerAdviceFn) {
            this.providerAdviceForAttempt = providerAdviceFn;
            return this;
        }

        /** Extra replay-sensitive flag beyond a stateful (previousResponseId/conversationId) request. */
        public Builder replaySensitive(boolean replaySensitive) {
            this.replaySensitive = replaySensitive;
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

        /** Injectable delay consumer (e.g. a no-op in tests). Defaults to {@link Thread#sleep}. */
        public Builder delayWaiter(LongConsumer delayWaiter) {
            this.delayWaiter = delayWaiter;
            return this;
        }

        /** Injectable jitter source for exponential backoff. */
        public Builder jitterRandom(Random jitterRandom) {
            this.jitterRandom = jitterRandom;
            return this;
        }

        /** Observes every failed attempt before retry policy evaluation. */
        public Builder attemptFailureListener(java.util.function.Consumer<Exception> listener) {
            this.attemptFailureListener = listener;
            return this;
        }

        public ModelRetry build() {
            return new ModelRetry(this);
        }
    }
}
