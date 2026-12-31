package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.guardrail.Guardrails;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Mirrors the reference's {@code noActiveAgentRun} flag: a fresh agent run announces itself with an
 * {@code agent_start} event carrying the input of its first turn, a continuing agent does not, a
 * handoff starts the cycle again, and only a handed-off agent can be re-checked by the handoff
 * input guardrails.
 */
class RunnerAgentStartTest {
    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new java.util.concurrent.ConcurrentHashMap<>();
        @Override public void save(String token, String json) { entries.put(token, json); }
        @Override public String take(String token) { return entries.remove(token); }
    }

    private static final Model.ToolSpec TRANSFER =
            new Model.ToolSpec("transfer", "transfer", Agent.objectSchema());

    private static List<Runner.Event> agentStarts(List<Runner.Event> events) {
        return events.stream().filter(event -> event.type() == Runner.EventType.AGENT_START).toList();
    }

    private static String text(Runner.Event event, int index) {
        return ((com.fasterxml.jackson.databind.JsonNode) event.items().get(index).data()).asText();
    }

    @Test
    void aFreshAgentRunAnnouncesItsFirstTurn() {
        var events = new ArrayList<Runner.Event>();
        var agent = Agent.builder("writer").model(request -> Model.Response.text("done")).build();

        new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(10, null, null, events::add));

        var starts = agentStarts(events);
        assertEquals(1, starts.size(), "one agent run means one announcement");
        assertEquals("writer", starts.get(0).agent());
        assertEquals(1, starts.get(0).turn());
        assertEquals(1, starts.get(0).items().size(), "the announcement carries the turn input");
        assertEquals("start", text(starts.get(0), 0));
    }

    @Test
    void aContinuingAgentDoesNotAnnounceAgain() {
        var events = new ArrayList<Runner.Event>();
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("lookup", "lookup", Agent.objectSchema()),
                        (ctx, args) -> json("found")))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(Model.Response.call("c1", "lookup", json(Map.of()))),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                        new Runner.Options(10, null, null, events::add)));

        assertEquals(1, agentStarts(events).size(), "the second turn continues the same agent");
    }

    @Test
    void aHandoffAnnouncesTheReceivingAgent() {
        var events = new ArrayList<Runner.Event>();
        var target = Agent.builder("target").model(request -> Model.Response.text("target done")).build();
        var writer = Agent.builder("writer")
                .action(new Agent.Handoff(TRANSFER, "target", null, null))
                .model(request -> new Model.Response(
                        List.of(Model.Response.call("c1", "transfer", json(Map.of()))),
                        new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null))
                .build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(writer, target)).run("writer", List.of(Model.Item.user("start")),
                        new Runner.Options(10, null, null, events::add)));

        var starts = agentStarts(events);
        assertEquals(List.of("writer", "target"), starts.stream().map(Runner.Event::agent).toList(),
                "a transfer starts a fresh agent run, so the receiver announces itself");
        assertTrue(starts.get(1).items().size() > 1, "the receiver gets the transferred history");
    }

    @Test
    void aResumedRunContinuesTheAgentInsteadOfAnnouncingIt() {
        var first = new ArrayList<Runner.Event>();
        var resumed = new ArrayList<Runner.Event>();
        var writes = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("write", "write", Agent.objectSchema()),
                        (ctx, args) -> json("written"), (ctx, args) -> true, null, null, null))
                .model(request -> writes.getAndIncrement() == 0
                        ? new Model.Response(List.of(Model.Response.call("c1", "write", json(Map.of()))),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("cfg", new Store()))
                .build());

        var paused = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", List.of(Model.Item.user("start")),
                        new Runner.Options(10, null, null, first::add)));
        assertEquals(1, agentStarts(first).size(), "the first turn announced the run");

        assertInstanceOf(Runner.Completed.class, runner.resume(paused.checkpoint(), true, null,
                new Cancellation(), resumed::add));

        assertEquals(0, agentStarts(resumed).size(), "a resumed run is a continuation of that agent");
    }

    @Test
    void aContinuingAgentIsNotRecheckedByTheHandoffGuardrails() {
        var checks = new AtomicInteger();
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer")
                .inputGuardrail(Guardrails.defineInput("writer-input", data -> {
                    checks.incrementAndGet();
                    return Guardrails.FunctionOutput.allow(json("ok"));
                }))
                .action(new Agent.Tool(new Model.ToolSpec("lookup", "lookup", Agent.objectSchema()),
                        (ctx, args) -> json("found")))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(Model.Response.call("c1", "lookup", json(Map.of()))),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .runHandoffInputGuardrails(true)
                .build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals(1, checks.get(),
                "only the initial input is checked; a same-agent continuation is not a handoff");
    }
}
