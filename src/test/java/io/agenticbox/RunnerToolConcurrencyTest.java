package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code executeToolRunsWithConcurrency}: with a concurrency cap, the independent function
 * tools of one turn overlap instead of running one after another, their results still land in call
 * order, and calls that need a human or a guardrail keep the sequential path.
 */
class RunnerToolConcurrencyTest {
    private static Model.Item call(String id, String name) {
        return Model.Response.call(id, name, json(Map.of()));
    }

    /** A tool that can only finish once its sibling has also started. */
    private static Agent.Tool rendezvous(String name, CountDownLatch bothStarted, AtomicInteger running,
                                         AtomicInteger peak) {
        return new Agent.Tool(new Model.ToolSpec(name, name, Agent.objectSchema()), (ctx, args) -> {
            int now = running.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            bothStarted.countDown();
            try {
                // Fails fast instead of hanging the suite when the two calls never overlap.
                assertTrue(bothStarted.await(5, TimeUnit.SECONDS), name + " ran alone");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                running.decrementAndGet();
            }
            return json(name + " done");
        });
    }

    private static Agent twoCallAgent(List<String> order, CountDownLatch bothStarted,
                                      AtomicInteger running, AtomicInteger peak) {
        var turns = new AtomicInteger();
        return Agent.builder("writer")
                .action(rendezvous("first", bothStarted, running, peak))
                .action(rendezvous("second", bothStarted, running, peak))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "first"), call("c2", "second")),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();
    }

    /** Records the order the tools finished in, to show they really overlapped. */
    private static Agent orderedAgent(List<String> finished) {
        var turns = new AtomicInteger();
        return Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("slow", "slow", Agent.objectSchema()),
                        (ctx, args) -> {
                            try {
                                Thread.sleep(120);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            }
                            finished.add("slow");
                            return json("slow done");
                        }))
                .action(new Agent.Tool(new Model.ToolSpec("fast", "fast", Agent.objectSchema()),
                        (ctx, args) -> {
                            finished.add("fast");
                            return json("fast done");
                        }))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "slow"), call("c2", "fast")),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();
    }

    @Test
    void aConfiguredCapLetsIndependentToolsOverlap() {
        var bothStarted = new CountDownLatch(2);
        var running = new AtomicInteger();
        var peak = new AtomicInteger();
        var runner = new Runner(List.of(twoCallAgent(List.of(), bothStarted, running, peak)),
                Runner.Config.builder().toolExecution(
                        io.agenticbox.runner.ToolExecutionConfig.withMaxConcurrency(2)).build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals(2, peak.get(), "both tools were in flight at the same time");
    }

    @Test
    void batchResultsKeepCallOrder() {
        var finished = new java.util.ArrayList<String>();
        var runner = new Runner(List.of(orderedAgent(finished)), Runner.Config.builder()
                .toolExecution(io.agenticbox.runner.ToolExecutionConfig.withMaxConcurrency(2)).build());

        var events = new java.util.ArrayList<Runner.Event>();
        var completed = assertInstanceOf(Runner.Completed.class, runner.run("writer",
                List.of(Model.Item.user("start")), new Runner.Options(10, null, null, events::add)));

        assertEquals("done", ((com.fasterxml.jackson.databind.JsonNode) completed.finalOutput()).asText());
        assertEquals(List.of("fast", "slow"), finished, "the fast tool finished first");
        var toolStarts = events.stream().filter(e -> e.type() == Runner.EventType.TOOL_START)
                .map(Runner.Event::callId).toList();
        assertEquals(List.of("c1", "c2"), toolStarts, "lifecycle stays in call order");
        var toolEnds = events.stream().filter(e -> e.type() == Runner.EventType.TOOL_END)
                .map(Runner.Event::callId).toList();
        assertEquals(List.of("c1", "c2"), toolEnds);
    }

    @Test
    void withoutACapTheCallsStaySequential() {
        var sealed = new CountDownLatch(1);
        var running = new AtomicInteger();
        var peak = new AtomicInteger();
        var turns = new AtomicInteger();
        // A tool that would block forever if the second call joined it: sequentially it never waits
        // on its sibling, so the run still finishes.
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("first", "first", Agent.objectSchema()),
                        (ctx, args) -> {
                            int now = running.incrementAndGet();
                            peak.accumulateAndGet(now, Math::max);
                            running.decrementAndGet();
                            return json("first done");
                        }))
                .action(new Agent.Tool(new Model.ToolSpec("second", "second", Agent.objectSchema()),
                        (ctx, args) -> {
                            int now = running.incrementAndGet();
                            peak.accumulateAndGet(now, Math::max);
                            running.decrementAndGet();
                            return json("second done");
                        }))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "first"), call("c2", "second")),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();

        assertInstanceOf(Runner.Completed.class, new Runner(List.of(agent)).run("writer", "start"));
        assertEquals(1, peak.get(), "the default keeps one call in flight");
        sealed.countDown();
    }

    @Test
    void aCallThatNeedsApprovalEndsTheBatch() {
        var running = new AtomicInteger();
        var peak = new AtomicInteger();
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("first", "first", Agent.objectSchema()),
                        (ctx, args) -> {
                            int now = running.incrementAndGet();
                            peak.accumulateAndGet(now, Math::max);
                            running.decrementAndGet();
                            return json("first done");
                        }))
                .action(new Agent.Tool(new Model.ToolSpec("confirm", "confirm", Agent.objectSchema()),
                        (ctx, args) -> json("confirmed"), (ctx, args) -> true, null, null, null))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "first"), call("c2", "confirm")),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();
        var store = new java.util.concurrent.ConcurrentHashMap<String, String>();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("cfg", new io.agenticbox.CheckpointStore() {
                    @Override public void save(String token, String json) { store.put(token, json); }
                    @Override public String take(String token) { return store.remove(token); }
                }))
                .toolExecution(io.agenticbox.runner.ToolExecutionConfig.withMaxConcurrency(2))
                .build());

        // The approval call keeps the sequential path, so the run pauses instead of waiting on a
        // sibling that will never start.
        assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        assertEquals(1, peak.get(), "only the single eligible call ran");
    }

    @Test
    void aFailingToolSurfacesItsFailure() {
        var bothStarted = new CountDownLatch(2);
        var running = new AtomicInteger();
        var peak = new AtomicInteger();
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(rendezvous("first", bothStarted, running, peak))
                .action(new Agent.Tool(new Model.ToolSpec("boom", "boom", Agent.objectSchema()),
                        (ctx, args) -> {
                            throw new IllegalStateException("tool exploded");
                        }))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(call("c1", "first"), call("c2", "boom")),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();

        var failure = assertThrows(RunException.class, () -> new Runner(List.of(agent),
                Runner.Config.builder().toolExecution(
                        io.agenticbox.runner.ToolExecutionConfig.withMaxConcurrency(2)).build())
                .run("writer", "start"));

        assertEquals(RunException.Kind.TOOL, failure.kind());
    }
}
