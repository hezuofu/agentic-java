package io.agenticbox;

import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.model.RetryDecision;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RunnerUsageTest {

    private static io.agenticbox.model.ModelSettings retryOnce() {
        return io.agenticbox.model.ModelSettings.builder()
                .retry(io.agenticbox.model.ModelRetrySettings.builder()
                        .maxRetries(1)
                        .policy(context -> RetryDecision.builder().retry(true).delayMs(0L).build())
                        .build())
                .build();
    }

    @Test
    void reportedFailedAttemptUsageIsAddedToSuccessfulResponse() {
        var attempts = new AtomicInteger();
        var agent = Agent.builder("writer")
                .settings(retryOnce())
                .model(request -> {
                    if (attempts.incrementAndGet() == 1) {
                        var failure = new IOException("provider failed");
                        ModelFailureUsage.report(request, failure, new Model.Usage(1, 4, 1));
                        throw failure;
                    }
                    return new Model.Response(List.of(Model.Item.assistant(Agent.json("ok"))),
                            new Model.Usage(1, 2, 3));
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals(2, completed.usage().requests());
        assertEquals(6, completed.usage().inputTokens());
        assertEquals(4, completed.usage().outputTokens());
        assertEquals(10, completed.usage().totalTokens());
        assertEquals(2, completed.usage().requestUsageEntries().size());
    }

    @Test
    void unknownFailedAttemptStillCountsAsOneRequestWithUsageEntry() {
        var attempts = new AtomicInteger();
        var endpoint = "responses.create";
        var successUsage = Model.Usage.of(new RequestUsage(2, 3, 5,
                Map.of(), Map.of(), endpoint));
        var agent = Agent.builder("writer")
                .settings(retryOnce())
                .model(request -> {
                    if (attempts.incrementAndGet() == 1) throw new IOException("provider failed");
                    return new Model.Response(List.of(Model.Item.assistant(Agent.json("ok"))), successUsage);
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals(2, completed.usage().requests());
        assertEquals(5, completed.usage().totalTokens());
        assertEquals(2, completed.usage().requestUsageEntries().size());
        var failedEntry = completed.usage().requestUsageEntries().get(0);
        assertEquals(0, failedEntry.inputTokens());
        assertEquals(0, failedEntry.outputTokens());
        assertEquals(endpoint, failedEntry.endpoint());
    }

    @Test
    void terminalFailureUsageIsAttachedOnceToRunException() {
        var agent = Agent.builder("writer")
                .model(request -> {
                    var failure = new IOException("provider failed");
                    ModelFailureUsage.report(request, failure, new Model.Usage(1, 7, 2));
                    throw failure;
                })
                .build();

        var failure = assertThrows(RunException.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));
        var usage = ModelFailureUsage.consume(failure);

        assertNotNull(usage);
        assertEquals(1, usage.requests());
        assertEquals(7, usage.inputTokens());
        assertEquals(2, usage.outputTokens());
        assertNull(ModelFailureUsage.consume(failure));
    }
}
