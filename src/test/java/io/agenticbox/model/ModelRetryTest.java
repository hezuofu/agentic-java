package io.agenticbox.model;

import io.agenticbox.Cancellation;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelRetryTest {

    private static final class HeadersException extends Exception {
        final Map<String, String> responseHeaders;
        HeadersException(Map<String, String> responseHeaders) {
            super("http error");
            this.responseHeaders = responseHeaders;
        }
    }

    private static IOException fail(String message) {
        return new IOException(message);
    }

    @Test
    void noPolicyMeansNoRetry() {
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            attempts.incrementAndGet();
            throw fail("boom");
        };
        ModelRetry retry = ModelRetry.builder().maxRetries(5).delayWaiter(d -> {
        }).build();
        assertThrows(IOException.class, () -> retry.execute(attempt));
        assertEquals(1, attempts.get());
    }

    @Test
    void retriesUpToMaxRetriesThenSucceeds() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            int n = attempts.incrementAndGet();
            if (n < 3) {
                throw fail("transient");
            }
            return "ok";
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(2)
                .policy(context -> RetryDecision.yes())
                .delayWaiter(d -> {
                })
                .build();
        assertEquals("ok", retry.execute(attempt));
        assertEquals(3, attempts.get());
    }

    @Test
    void policyTrueWithZeroMaxRetriesDoesNotRetry() {
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            attempts.incrementAndGet();
            throw fail("boom");
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(0)
                .policy(context -> RetryDecision.yes())
                .delayWaiter(d -> {
                })
                .build();
        assertThrows(IOException.class, () -> retry.execute(attempt));
        assertEquals(1, attempts.get());
    }

    @Test
    void exhaustedRetriesRethrowsLastError() {
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            attempts.incrementAndGet();
            throw fail("still failing");
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(3)
                .policy(context -> RetryDecision.yes())
                .delayWaiter(d -> {
                })
                .build();
        IOException error = assertThrows(IOException.class, () -> retry.execute(attempt));
        assertEquals("still failing", error.getMessage());
        assertEquals(4, attempts.get());
    }

    @Test
    void abortSignalVetoesRetry() {
        Cancellation signal = new Cancellation();
        signal.cancel();
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            attempts.incrementAndGet();
            throw fail("network error");
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(5)
                .policy(context -> RetryDecision.yes())
                .signal(signal)
                .delayWaiter(d -> {
                })
                .build();
        assertThrows(IOException.class, () -> retry.execute(attempt));
        assertEquals(1, attempts.get());
    }

    @Test
    void abortLikeExceptionVetoesRetry() {
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            attempts.incrementAndGet();
            throw new java.util.concurrent.CancellationException("cancelled");
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(5)
                .policy(context -> RetryDecision.yes())
                .delayWaiter(d -> {
                })
                .build();
        assertThrows(java.util.concurrent.CancellationException.class, () -> retry.execute(attempt));
        assertEquals(1, attempts.get());
    }

    @Test
    void emittedStreamEventVetoesRetry() {
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            attempts.incrementAndGet();
            throw fail("boom");
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(5)
                .policy(context -> RetryDecision.yes())
                .emittedEvent(true)
                .delayWaiter(d -> {
                })
                .build();
        assertThrows(IOException.class, () -> retry.execute(attempt));
        assertEquals(1, attempts.get());
    }

    @Test
    void rawModelEventAloneVetoesRetry() {
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            attempts.incrementAndGet();
            throw fail("boom");
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(5)
                .policy(context -> RetryDecision.yes())
                .emittedRawModelEvent(true)
                .delayWaiter(d -> {
                })
                .build();
        assertThrows(IOException.class, () -> retry.execute(attempt));
        assertEquals(1, attempts.get());
    }

    @Test
    void unsafeProviderReplayRequiresApprovalOnStatefulRequest() {
        ModelRetryAdvice unsafe = ModelRetryAdvice.builder().replaySafety(ReplaySafety.UNSAFE).build();
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            attempts.incrementAndGet();
            throw fail("boom");
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(5)
                .policy(context -> RetryDecision.yes())
                .providerAdvice(unsafe)
                .previousResponseId("resp-1")
                .delayWaiter(d -> {
                })
                .build();
        assertThrows(IOException.class, () -> retry.execute(attempt));
        assertEquals(1, attempts.get());
    }

    @Test
    void unsafeProviderReplayRetriesWhenApproved() throws Exception {
        ModelRetryAdvice unsafe = ModelRetryAdvice.builder().replaySafety(ReplaySafety.UNSAFE).build();
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            int n = attempts.incrementAndGet();
            if (n == 1) {
                throw fail("boom");
            }
            return "ok";
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(5)
                .policy(context -> RetryDecision.yes().withApproveUnsafeReplay(true))
                .providerAdvice(unsafe)
                .previousResponseId("resp-1")
                .delayWaiter(d -> {
                })
                .build();
        assertEquals("ok", retry.execute(attempt));
        assertEquals(2, attempts.get());
    }

    @Test
    void unsafeStreamingVetoBlocksEvenWithApprovalUnlessAllowed() throws Exception {
        ModelRetryAdvice unsafe = ModelRetryAdvice.builder().replaySafety(ReplaySafety.UNSAFE).build();

        AtomicInteger vetoedAttempts = new AtomicInteger();
        Attempt<String> vetoed = () -> {
            vetoedAttempts.incrementAndGet();
            throw fail("boom");
        };
        ModelRetry vetoing = ModelRetry.builder()
                .maxRetries(5)
                .stream(true)
                .policy(context -> RetryDecision.yes().withApproveUnsafeReplay(true))
                .providerAdvice(unsafe)
                .delayWaiter(d -> {
                })
                .build();
        assertThrows(IOException.class, () -> vetoing.execute(vetoed));
        assertEquals(1, vetoedAttempts.get());

        AtomicInteger allowedAttempts = new AtomicInteger();
        Attempt<String> allowed = () -> {
            int n = allowedAttempts.incrementAndGet();
            if (n == 1) {
                throw fail("boom");
            }
            return "ok";
        };
        ModelRetry allowing = ModelRetry.builder()
                .maxRetries(5)
                .stream(true)
                .allowUnsafeStreamReplayApproval(true)
                .policy(context -> RetryDecision.yes().withApproveUnsafeReplay(true))
                .providerAdvice(unsafe)
                .delayWaiter(d -> {
                })
                .build();
        assertEquals("ok", allowing.execute(allowed));
        assertEquals(2, allowedAttempts.get());
    }

    @Test
    void retryAfterDelayIsUsedWhenNormalizedProvidesIt() throws Exception {
        List<Long> delays = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        HeadersException error = new HeadersException(Map.of("retry-after-ms", "500"));
        Attempt<String> attempt = () -> {
            int n = attempts.incrementAndGet();
            if (n == 1) {
                throw error;
            }
            return "ok";
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(2)
                .policy(RetryPolicy.retryAfter())
                .delayWaiter(delays::add)
                .build();
        assertEquals("ok", retry.execute(attempt));
        assertEquals(List.of(500L), delays);
    }

    @Test
    void nonJitterBackoffUsesFixedExponentialDelays() throws Exception {
        List<Long> delays = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        ModelRetryBackoffSettings backoff = ModelRetryBackoffSettings.builder()
                .initialDelayMs(1_000)
                .maxDelayMs(10_000)
                .multiplier(2)
                .jitter(false)
                .build();
        Attempt<String> attempt = () -> {
            int n = attempts.incrementAndGet();
            if (n < 3) {
                throw fail("boom");
            }
            return "ok";
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(5)
                .policy(context -> RetryDecision.yes())
                .backoff(backoff)
                .delayWaiter(delays::add)
                .build();
        assertEquals("ok", retry.execute(attempt));
        assertEquals(List.of(1_000L, 2_000L), delays);
    }

    @Test
    void policyDelayOverridesRetryAfterAndBackoff() throws Exception {
        List<Long> delays = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        Attempt<String> attempt = () -> {
            int n = attempts.incrementAndGet();
            if (n == 1) {
                throw new HeadersException(Map.of("retry-after-ms", "900"));
            }
            return "ok";
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(2)
                .policy(context -> RetryDecision.yes().withDelayMs(42L))
                .delayWaiter(delays::add)
                .build();
        assertEquals("ok", retry.execute(attempt));
        assertEquals(List.of(42L), delays);
    }

    @Test
    void adviceFunctionIsInvokedPerFailure() throws Exception {
        AtomicInteger adviceCalls = new AtomicInteger();
        List<Long> delays = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(2)
                .providerAdvice(error -> {
                    adviceCalls.incrementAndGet();
                    return ModelRetryAdvice.builder().retryAfterMs(300L).build();
                })
                .policy(RetryPolicy.retryAfter())
                .delayWaiter(delays::add)
                .build();
        Attempt<String> attempt = () -> {
            int n = attempts.incrementAndGet();
            if (n == 1) {
                throw fail("boom");
            }
            return "ok";
        };
        assertEquals("ok", retry.execute(attempt));
        assertEquals(1, adviceCalls.get());
        assertEquals(List.of(300L), delays);
    }

    @Test
    void jitterBackoffStaysWithinCappedRange() throws Exception {
        List<Long> delays = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        ModelRetryBackoffSettings backoff = ModelRetryBackoffSettings.builder()
                .initialDelayMs(1_000)
                .maxDelayMs(4_000)
                .multiplier(2)
                .jitter(true)
                .build();
        Attempt<String> attempt = () -> {
            int n = attempts.incrementAndGet();
            if (n < 3) {
                throw fail("boom");
            }
            return "ok";
        };
        ModelRetry retry = ModelRetry.builder()
                .maxRetries(5)
                .policy(context -> RetryDecision.yes())
                .backoff(backoff)
                .jitterRandom(new java.util.Random(42))
                .delayWaiter(delays::add)
                .build();
        assertEquals("ok", retry.execute(attempt));
        assertEquals(2, delays.size());
        for (long delay : delays) {
            assertTrue(delay > 0 && delay <= 4_000, "jittered delay out of range: " + delay);
        }
    }
}
