package io.agenticbox.model;

import java.util.HashSet;
import java.util.Set;

/**
 * Runtime-only retry policy. Decides whether a failed model attempt should be retried.
 *
 * <p>Mirrors the TypeScript {@code RetryPolicy}. The built-in factories reproduce the
 * {@code retryPolicies} object, including the internal hard-veto / delegable-replay-veto /
 * replay-safe-approval markers used by {@code providerSuggested}, {@code any} and {@code all}.
 */
@FunctionalInterface
public interface RetryPolicy {
    RetryDecision evaluate(RetryPolicyContext context);

    /** Never retry. */
    static RetryPolicy never() {
        return context -> RetryDecision.no();
    }

    /** Retry only when the provider explicitly suggested a retry. */
    static RetryPolicy providerSuggested() {
        return context -> {
            ModelRetryAdvice advice = context.providerAdvice();
            Boolean suggested = advice == null ? null : advice.suggested();
            ReplaySafety safety = advice == null || advice.replaySafety() == null
                    ? ReplaySafety.UNKNOWN
                    : advice.replaySafety();
            if (Boolean.FALSE.equals(suggested)) {
                RetryDecision veto = RetryDecision.no().withReason(advice == null ? null : advice.reason());
                return safety == ReplaySafety.UNSAFE ? veto.asDelegableReplayVeto() : veto.asHardVeto();
            }
            if (!Boolean.TRUE.equals(suggested)) {
                return RetryDecision.no();
            }
            Long delayMs = advice == null ? null : advice.retryAfterMs();
            if (delayMs == null) {
                delayMs = context.normalized().retryAfterMs();
            }
            RetryDecision decision = RetryDecision.yes()
                    .withDelayMs(delayMs)
                    .withReason(advice == null ? null : advice.reason());
            return safety == ReplaySafety.SAFE ? decision.asReplaySafeApproval() : decision;
        };
    }

    /** Retry when the normalized error looks like a transient transport/connectivity problem. */
    static RetryPolicy networkError() {
        return context -> RetryDecision.of(context.normalized().isNetworkError());
    }

    /** Retry when the normalized error exposes one of the given HTTP status codes. */
    static RetryPolicy httpStatus(int... statuses) {
        Set<Integer> allowed = new HashSet<>();
        for (int status : statuses) {
            allowed.add(status);
        }
        return context -> context.normalized().statusCode() != null
                && allowed.contains(context.normalized().statusCode())
                ? RetryDecision.yes()
                : RetryDecision.no();
    }

    /** Retry when the error carries a {@code retry-after} hint, using it as the delay. */
    static RetryPolicy retryAfter() {
        return context -> {
            Long retryAfterMs = context.normalized().retryAfterMs();
            return retryAfterMs == null
                    ? RetryDecision.no()
                    : RetryDecision.yes().withDelayMs(retryAfterMs);
        };
    }

    /** Retry if any of the given policies returns a retry; first retry decision wins. */
    static RetryPolicy any(RetryPolicy... policies) {
        return context -> {
            RetryDecision firstRetry = null;
            RetryDecision lastObjectDecision = null;
            RetryDecision delegableReplayVeto = null;
            for (RetryPolicy policy : policies) {
                RetryDecision decision = policy.evaluate(context);
                if (decision.isHardVeto()) {
                    if (decision.isDelegableReplayVeto()) {
                        if (delegableReplayVeto == null) {
                            delegableReplayVeto = decision;
                        }
                        continue;
                    }
                    return decision;
                }
                if (decision.retry()) {
                    boolean approve = (firstRetry != null && Boolean.TRUE.equals(firstRetry.approveUnsafeReplay()))
                            || Boolean.TRUE.equals(decision.approveUnsafeReplay());
                    if (firstRetry == null || (decision.isReplaySafeApproval() && !firstRetry.isReplaySafeApproval())) {
                        firstRetry = decision;
                    }
                    firstRetry = withUnsafeReplayApproval(firstRetry, approve);
                    continue;
                }
                if (isObjectDecision(decision)) {
                    lastObjectDecision = decision;
                }
            }
            if (delegableReplayVeto != null) {
                return firstRetry != null
                        ? resolveDelegableReplayVeto(delegableReplayVeto, firstRetry)
                        : delegableReplayVeto;
            }
            if (firstRetry != null) {
                return firstRetry;
            }
            return lastObjectDecision != null ? lastObjectDecision : RetryDecision.no();
        };
    }

    /** Retry only if all of the given policies return a retry, merging delay/reason/approval. */
    static RetryPolicy all(RetryPolicy... policies) {
        return context -> {
            if (policies.length == 0) {
                return RetryDecision.no();
            }
            RetryDecision merged = RetryDecision.builder().retry(true).build();
            RetryDecision delegableReplayVeto = null;
            for (RetryPolicy policy : policies) {
                RetryDecision decision = policy.evaluate(context);
                if (decision.isHardVeto()) {
                    if (decision.isDelegableReplayVeto()) {
                        if (delegableReplayVeto == null) {
                            delegableReplayVeto = decision;
                        }
                        continue;
                    }
                    return decision;
                }
                if (!decision.retry()) {
                    return RetryDecision.no();
                }
                if (decision.delayMs() != null) {
                    merged = merged.withDelayMs(decision.delayMs());
                }
                if (decision.reason() != null) {
                    merged = merged.withReason(decision.reason());
                }
                if (Boolean.TRUE.equals(decision.approveUnsafeReplay())) {
                    merged = merged.withApproveUnsafeReplay(true);
                }
                if (decision.isReplaySafeApproval()) {
                    merged = merged.asReplaySafeApproval();
                }
            }
            if (delegableReplayVeto != null) {
                return resolveDelegableReplayVeto(delegableReplayVeto, merged);
            }
            return merged;
        };
    }

    // ---------------------------------------------------------------------
    // Internal combinators (package-private)
    // ---------------------------------------------------------------------

    /** A boolean-like decision carries none of the object-only fields. */
    private static boolean isObjectDecision(RetryDecision decision) {
        return decision.delayMs() != null || decision.reason() != null || decision.approveUnsafeReplay() != null;
    }

    private static RetryDecision withUnsafeReplayApproval(RetryDecision decision, boolean approve) {
        if (!approve || Boolean.TRUE.equals(decision.approveUnsafeReplay())) {
            return decision;
        }
        RetryDecision approved = decision.withApproveUnsafeReplay(true);
        return decision.isReplaySafeApproval() ? approved.asReplaySafeApproval() : approved;
    }

    private static RetryDecision resolveDelegableReplayVeto(RetryDecision veto, RetryDecision approving) {
        if (!approving.retry() || !Boolean.TRUE.equals(approving.approveUnsafeReplay())) {
            return veto;
        }
        RetryDecision resolved = RetryDecision.builder()
                .retry(true)
                .delayMs(approving.delayMs())
                .reason(approving.reason() != null ? approving.reason() : veto.reason())
                .approveUnsafeReplay(true)
                .build();
        return approving.isReplaySafeApproval() ? resolved.asReplaySafeApproval() : resolved;
    }
}
