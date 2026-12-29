package io.agenticbox;

import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.error.ModelTimeoutException;
import io.agenticbox.model.RetryDecision;
import io.agenticbox.model.RetryPolicy;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RunnerTimeoutTest {

    @AfterEach
    void clearInterruption() {
        Thread.interrupted();
    }

    @Test
    void interruptsSlowModelAndClearsHandledTimeoutInterrupt() {
        var agent = Agent.builder("writer")
                .settings(io.agenticbox.model.ModelSettings.builder().timeoutMs(20L).build())
                .model(request -> {
                    try {
                        Thread.sleep(5_000);
                    } catch (InterruptedException swallowed) {
                        // Simulates an adapter that swallows interruption and returns normally.
                    }
                    return Model.Response.text("late");
                })
                .build();

        var failure = assertThrows(ModelTimeoutException.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));

        assertEquals(20, failure.timeoutMs());
        assertFalse(Thread.currentThread().isInterrupted());
    }

    @Test
    void explicitModelTimeoutIsNotConvertedToRunException() {
        var timeout = new ModelTimeoutException(12, new InterruptedException("interrupted"));
        var agent = Agent.builder("writer")
                .model(request -> { throw timeout; })
                .build();

        var failure = assertThrows(ModelTimeoutException.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));

        assertSame(timeout, failure);
        assertFalse(io.agenticbox.model.ModelRetryNormalizedError.extract(timeout).isAbort());
    }

    @Test
    void externalCancellationTakesPriorityOverTimeout() {
        var cancellation = new Cancellation();
        var agent = Agent.builder("writer")
                .settings(io.agenticbox.model.ModelSettings.builder().timeoutMs(20L).build())
                .model(request -> {
                    try {
                        Thread.sleep(5_000);
                    } catch (InterruptedException interrupted) {
                        request.cancellation().cancel();
                        throw new CancellationException("Agent run cancelled");
                    }
                    return Model.Response.text("late");
                })
                .build();

        assertThrows(CancellationException.class, () -> new Runner(List.of(agent))
                .run("writer", List.of(Model.Item.user("start")),
                        new Runner.Options(1, null, cancellation, null)));
        assertTrue(cancellation.isCancelled());
    }

    @Test
    void timeoutCanBeRetriedUnderExplicitPolicy() {
        var attempts = new AtomicInteger();
        RetryPolicy retryTimeouts = context -> context.error() instanceof ModelTimeoutException
                ? RetryDecision.builder().retry(true).delayMs(0L).build()
                : RetryDecision.no();
        var settings = io.agenticbox.model.ModelSettings.builder()
                .timeoutMs(20L)
                .retry(io.agenticbox.model.ModelRetrySettings.builder()
                        .maxRetries(1)
                        .policy(retryTimeouts)
                        .build())
                .build();
        var agent = Agent.builder("writer")
                .settings(settings)
                .model(request -> {
                    if (attempts.incrementAndGet() == 1) Thread.sleep(5_000);
                    return Model.Response.text("recovered");
                })
                .build();

        var result = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals("recovered", result.finalOutput().asText());
        assertEquals(2, attempts.get());
        assertFalse(Thread.currentThread().isInterrupted());
    }
}
