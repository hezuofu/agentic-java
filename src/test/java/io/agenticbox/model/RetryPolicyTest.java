package io.agenticbox.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetryPolicyTest {

    private static RetryPolicyContext ctx(ModelRetryNormalizedError normalized) {
        return RetryPolicyContext.builder().error(new Exception("boom")).normalized(normalized).build();
    }

    private static RetryPolicyContext ctx(ModelRetryNormalizedError normalized, ModelRetryAdvice advice) {
        return RetryPolicyContext.builder()
                .error(new Exception("boom"))
                .normalized(normalized)
                .providerAdvice(advice)
                .build();
    }

    private static ModelRetryNormalizedError norm(Integer statusCode, Long retryAfterMs, boolean network) {
        return ModelRetryNormalizedError.of(statusCode, retryAfterMs, null, network, false);
    }

    @Test
    void neverReturnsNo() {
        assertFalse(RetryPolicy.never().evaluate(ctx(norm(null, null, false))).retry());
    }

    @Test
    void networkErrorMatchesNetworkFlag() {
        assertTrue(RetryPolicy.networkError().evaluate(ctx(norm(null, null, true))).retry());
        assertFalse(RetryPolicy.networkError().evaluate(ctx(norm(null, null, false))).retry());
    }

    @Test
    void httpStatusMatchesConfiguredStatuses() {
        RetryPolicy policy = RetryPolicy.httpStatus(429, 503);
        assertTrue(policy.evaluate(ctx(norm(429, null, false))).retry());
        assertTrue(policy.evaluate(ctx(norm(503, null, false))).retry());
        assertFalse(policy.evaluate(ctx(norm(500, null, false))).retry());
        assertFalse(policy.evaluate(ctx(norm(null, null, false))).retry());
    }

    @Test
    void retryAfterUsesNormalizedDelay() {
        RetryDecision decision = RetryPolicy.retryAfter().evaluate(ctx(norm(null, 1_500L, false)));
        assertTrue(decision.retry());
        assertEquals(1_500L, decision.delayMs());
        assertFalse(RetryPolicy.retryAfter().evaluate(ctx(norm(null, null, false))).retry());
    }

    @Test
    void providerSuggestedPositiveUsesAdviceDelay() {
        ModelRetryAdvice advice = ModelRetryAdvice.builder().suggested(true).retryAfterMs(250L).reason("slow").build();
        RetryDecision decision = RetryPolicy.providerSuggested().evaluate(ctx(norm(null, null, false), advice));
        assertTrue(decision.retry());
        assertEquals(250L, decision.delayMs());
        assertEquals("slow", decision.reason());
    }

    @Test
    void providerSuggestedNegativeVetoes() {
        ModelRetryAdvice advice = ModelRetryAdvice.builder().suggested(false).reason("no").build();
        assertFalse(RetryPolicy.providerSuggested().evaluate(ctx(norm(null, null, true), advice)).retry());
    }

    @Test
    void providerSuggestedNeutralReturnsNo() {
        ModelRetryAdvice advice = ModelRetryAdvice.builder().build();
        assertFalse(RetryPolicy.providerSuggested().evaluate(ctx(norm(null, null, true), advice)).retry());
    }

    @Test
    void anyRetriesWhenAnyPolicyRetries() {
        RetryPolicy policy = RetryPolicy.any(RetryPolicy.httpStatus(429), RetryPolicy.retryAfter());
        RetryDecision byStatus = policy.evaluate(ctx(norm(429, null, false)));
        assertTrue(byStatus.retry());
        RetryDecision byRetryAfter = policy.evaluate(ctx(norm(null, 800L, false)));
        assertTrue(byRetryAfter.retry());
        assertEquals(800L, byRetryAfter.delayMs());
        assertFalse(policy.evaluate(ctx(norm(500, null, false))).retry());
    }

    @Test
    void anyPropagatesHardVeto() {
        ModelRetryAdvice vetoAdvice = ModelRetryAdvice.builder().suggested(false).reason("hard no").build();
        RetryPolicy policy = RetryPolicy.any(RetryPolicy.networkError(), RetryPolicy.providerSuggested());
        RetryDecision decision = policy.evaluate(ctx(norm(null, null, true), vetoAdvice));
        assertFalse(decision.retry());
        assertEquals("hard no", decision.reason());
    }

    @Test
    void allRetriesWhenEveryPolicyRetries() {
        RetryPolicy policy = RetryPolicy.all(RetryPolicy.httpStatus(429), RetryPolicy.retryAfter());
        RetryDecision decision = policy.evaluate(ctx(norm(429, 2_000L, false)));
        assertTrue(decision.retry());
        assertEquals(2_000L, decision.delayMs());
    }

    @Test
    void allReturnsNoWhenAnyPolicyDeclines() {
        RetryPolicy policy = RetryPolicy.all(RetryPolicy.httpStatus(429), RetryPolicy.retryAfter());
        assertFalse(policy.evaluate(ctx(norm(429, null, false))).retry());
        assertFalse(policy.evaluate(ctx(norm(500, 2_000L, false))).retry());
    }

    @Test
    void allWithZeroPoliciesReturnsNo() {
        assertFalse(RetryPolicy.all().evaluate(ctx(norm(null, null, false))).retry());
    }
}
