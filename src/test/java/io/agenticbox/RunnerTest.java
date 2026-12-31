package io.agenticbox;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import static io.agenticbox.Agent.json;
import static io.agenticbox.Model.Item.user;
import static io.agenticbox.Model.Response.*;
import static org.junit.jupiter.api.Assertions.*;

class RunnerTest {
    static final ObjectNode EMPTY = (ObjectNode) Agent.objectSchema().deepCopy();
    static Model.ToolSpec spec(String name) { return new Model.ToolSpec(name, name, Agent.objectSchema()); }
    static Runner.Completed completed(Runner.Result result) { return assertInstanceOf(Runner.Completed.class, result); }
    static Runner.Paused paused(Runner.Result result) { return assertInstanceOf(Runner.Paused.class, result); }

    @Test void namedProviderAndToolRoundTrip() {
        var usingTool = new AtomicInteger();
        var tool = new Agent.Tool(spec("measure"), (ctx, args) -> json(args.get("count").intValue() * 2));
        var agent = Agent.builder("writer").instructions("Summarize the count").modelName("local").action(tool).build();
        Model model = request -> {
            assertEquals("Summarize the count", request.instructions());
            assertEquals(List.of(tool.spec()), request.tools());
            if (usingTool.getAndIncrement() == 0) return of(call("count-1", "measure", json(Map.of("count", 3))));
            assertEquals(6, request.history().get(2).data().intValue());
            return text("There are six.");
        };
        var runner = new Runner(List.of(agent), name -> { assertEquals("local", name); return model; },
                null, new Runner.Retry(1, e -> false), null);
        var result = completed(runner.run("writer", "Count the items."));
        assertEquals("There are six.", result.finalOutput().asText());
        assertEquals(2, result.usage().requests());
        assertEquals(4, result.newItems().size());
    }

    @Test void nestedApprovalResumesWithoutReplayingPriorTools() {
        var before = new AtomicInteger();
        var approved = new AtomicInteger();
        var policy = new AtomicInteger();
        var innerTurns = new AtomicInteger();
        var draft = Agent.builder("draft").model(req -> innerTurns.getAndIncrement() == 0
                ? of(call("a", "prepare", EMPTY), call("b", "review", EMPTY)) : text("approved draft"))
                .action(new Agent.Tool(spec("prepare"), (ctx, args) -> json(before.incrementAndGet())))
                .action(new Agent.Tool(spec("review"), (ctx, args) -> json(approved.incrementAndGet()),
                        (ctx, args) -> policy.incrementAndGet() > 0, null, null, null)).build();
        var coordinator = Agent.builder("coordinator").action(new Agent.AgentTool(spec("draft"), "draft", null))
                .model(req -> req.history().size() == 1 ? of(call("outer", "draft", EMPTY))
                        : text(req.history().get(2).data().asText())).build();
        var session = new Session.Memory();
        var runner = new Runner(List.of(coordinator, draft));
        var waiting = paused(runner.run("coordinator", List.of(user("write")), new Runner.Options(4, session, null, null)));
        assertEquals("b", waiting.call().id());
        assertEquals("draft", waiting.agent());
        assertEquals(1, before.get());
        assertEquals(0, approved.get());
        assertTrue(session.snapshot().items().isEmpty());
        var result = completed(runner.resume(waiting.checkpoint(), true));
        assertEquals("approved draft", result.finalOutput().asText());
        assertEquals(4, result.usage().requests());
        assertEquals(1, before.get());
        assertEquals(1, approved.get());
        assertEquals(1, policy.get());
        assertEquals(result.newItems(), session.snapshot().items());
        assertEquals(RunException.Kind.CHECKPOINT, assertThrows(RunException.class,
                () -> runner.resume(waiting.checkpoint(), true)).kind());
    }

    @Test void deniedApprovalProvidesResultWithoutExecutingHandler() {
        var agent = Agent.builder("writer").model(req -> req.history().size() == 1 ? of(call("1", "review", EMPTY))
                : text(req.history().get(2).data().get("error").asText()))
                .action(new Agent.Tool(spec("review"), (ctx, args) -> fail("Rejected tool must not execute"),
                        (ctx, args) -> true, null, null, null)).build();
        var runner = new Runner(List.of(agent));
        var waiting = paused(runner.run("writer", "write"));
        assertEquals("Tool execution was not approved.", completed(runner.resume(waiting.checkpoint(), false)).finalOutput().asText());
    }

    @Test void serializedCheckpointRestoresAcrossRunnersWithOriginalSessionAndBudget() {
        var executed = new AtomicInteger();
        var worker = Agent.builder("draft").model(r -> r.history().size() == 1
                ? of(call("inner", "review", EMPTY)) : text("reviewed"))
                .action(new Agent.Tool(spec("review"), (ctx, args) -> json(executed.incrementAndGet()),
                        (ctx, args) -> true, null, null, null)).build();
        var root = Agent.builder("writer").model(r -> of(call("outer", "draft", EMPTY)))
                .toolUse(Agent.ToolUse.FIRST_RESULT_AS_FINAL)
                .action(new Agent.AgentTool(spec("draft"), "draft", null)).build();
        var binding = new Runner.DurableApprovals("test-config-v1", new CheckpointStore.Memory());
        var retry = new Runner.Retry(1, e -> false);
        var session = new Session.Memory();
        var first = new Runner(List.of(root, worker), null, null, retry, null, binding);
        var waiting = paused(first.run("writer", List.of(user("write")), new Runner.Options(3, session, null, null)));
        var second = new Runner(List.of(root, worker), null, null, retry, null, binding);
        var result = completed(second.resume(waiting.checkpoint(), true, session, null, null));
        assertEquals(waiting.runId(), result.runId());
        assertEquals(3, result.usage().requests());
        assertEquals("reviewed", result.finalOutput().asText());
        assertEquals(1, executed.get());
        assertEquals(1, session.snapshot().revision());
        assertEquals(RunException.Kind.CHECKPOINT, assertThrows(RunException.class,
                () -> first.resume(waiting.checkpoint(), true, session, null, null)).kind());
    }

    @Test void staleSessionRejectsApprovalBeforeToolExecution() {
        var agent = Agent.builder("writer").model(req -> of(call("1", "review", EMPTY)))
                .action(new Agent.Tool(spec("review"), (ctx, args) -> fail("Stale session must not execute tool"),
                        (ctx, args) -> true, null, null, null)).build();
        var runner = new Runner(List.of(agent));
        var session = new Session.Memory();
        var waiting = paused(runner.run("writer", List.of(user("write")), new Runner.Options(2, session, null, null)));
        assertTrue(session.append(0, List.of(user("concurrent update"))));
        assertEquals(RunException.Kind.SESSION_CONFLICT, assertThrows(RunException.class,
                () -> runner.resume(waiting.checkpoint(), true)).kind());
        assertEquals(1, session.snapshot().items().size());
    }

    @Test void handoffChangesModelAndFiltersHistoryButKeepsAuditItems() {
        var target = Agent.builder("editor").model(req -> {
            assertEquals(List.of(user("filtered")), req.history());
            return text("edited");
        }).build();
        var source = Agent.builder("writer").model(req -> of(call("t", "transfer", EMPTY)))
                .action(new Agent.Handoff(spec("transfer"), "editor", null, history -> List.of(user("filtered")))).build();
        var result = completed(new Runner(List.of(source, target)).run("writer", "original"));
        assertEquals("editor", result.lastAgent());
        assertEquals("edited", result.finalOutput().asText());
        assertEquals(user("original"), result.newItems().get(0));
        assertEquals("editor", result.newItems().get(2).data().get("transferredTo").asText());
    }

    @Test void validatesEntireToolBatchBeforeSideEffects() {
        var tool = new Agent.Tool(spec("measure"), (ctx, args) -> fail("Invalid batch must not run"));
        var agent = Agent.builder("writer").action(tool).model(req -> of(call("1", "measure", EMPTY),
                call("2", "measure", json(42)))).build();
        assertEquals(RunException.Kind.SCHEMA, assertThrows(RunException.class,
                () -> new Runner(List.of(agent)).run("writer", "write")).kind());
    }

    @Test void outputGuardsSuppressProvisionalDeltasAndPreventCommit() {
        Model streaming = new Model() {
            @Override public Response respond(Request request) { return text("private candidate"); }
            @Override public Response stream(Request request, Consumer<String> delta) {
                delta.accept("private candidate"); return respond(request);
            }
        };
        var agent = Agent.builder("writer").model(streaming).outputGuard((ctx, output) -> { throw new IOException(); }).build();
        var session = new Session.Memory();
        var received = new ArrayList<Runner.Event>();
        assertEquals(RunException.Kind.GUARDRAIL, assertThrows(RunException.class, () -> new Runner(List.of(agent))
                .run("writer", List.of(user("write")), new Runner.Options(2, session, null, received::add))).kind());
        assertTrue(received.stream().noneMatch(e -> e.type() == Runner.EventType.TEXT_DELTA));
        assertTrue(session.snapshot().items().isEmpty());
    }

    @Test void streamsDeltasWithoutTracePayloadAndRetriesBeforePublishing() {
        var attempts = new AtomicInteger();
        var stream = new ArrayList<Runner.Event>();
        var trace = new ArrayList<Runner.Event>();
        Model model = new Model() {
            @Override public Response respond(Request request) { return text("good"); }
            @Override public Response stream(Request request, Consumer<String> delta) throws IOException {
                if (attempts.incrementAndGet() == 1) throw new IOException("redacted");
                delta.accept("go"); delta.accept("od"); return respond(request);
            }
        };
        var runner = new Runner(List.of(Agent.builder("writer").model(model).build()), null, null,
                new Runner.Retry(2, e -> e instanceof IOException), trace::add);
        assertEquals("good", completed(runner.run("writer", List.of(user("write")),
                new Runner.Options(1, null, null, stream::add))).finalOutput().asText());
        assertEquals(List.of("go", "od"), stream.stream().filter(e -> e.delta() != null).map(Runner.Event::delta).toList());
        assertTrue(trace.stream().noneMatch(e -> e.delta() != null));
        assertEquals(2, attempts.get());
    }

    @Test void cancellationAndMaxTurnsDoNotCommitSession() {
        var tool = new Agent.Tool(spec("repeat"), (ctx, args) -> json("done"));
        var agent = Agent.builder("writer").model(req -> of(call("1", "repeat", EMPTY))).action(tool).build();
        var runner = new Runner(List.of(agent));
        var session = new Session.Memory();
        var cancellation = new Cancellation();
        var options = new Runner.Options(1, session, cancellation, null);
        assertEquals(RunException.Kind.MAX_TURNS, assertThrows(RunException.class,
                () -> runner.run("writer", List.of(user("write")), options)).kind());
        cancellation.cancel();
        assertThrows(CancellationException.class, () -> runner.run("writer", List.of(user("write")), options));
        assertTrue(session.snapshot().items().isEmpty());
    }

    @Test void structuredOutputsAreValidatedAndDefensivelyCopied() {
        var schema = json(Map.of("type", "object", "required", List.of("title"),
                "properties", Map.of("title", Map.of("type", "string"))));
        var agent = Agent.builder("writer").outputSchema(schema)
                .model(req -> of(Model.Item.assistant(json(Map.of("title", "Episode one"))))).build();
        var result = completed(new Runner(List.of(agent)).run("writer", "write"));
        ((ObjectNode) result.finalOutput()).remove("title");
        assertEquals("Episode one", result.finalOutput().get("title").asText());
        var bad = Agent.builder("writer").outputSchema(schema).model(req -> text("not structured")).build();
        // A rejected final output is a model-behavior failure, which is the error class the
        // reference hands to run error handlers.
        assertThrows(io.agenticbox.error.ModelBehaviorException.class,
                () -> new Runner(List.of(bad)).run("writer", "write"));
    }

    @Test void nextTurnReadsCommittedHistory() {
        var agent = Agent.builder("writer").model(req -> text(req.history().get(0).data().asText())).build();
        var runner = new Runner(List.of(agent));
        var session = new Session.Memory();
        var options = new Runner.Options(1, session, null, null);
        completed(runner.run("writer", List.of(user("first")), options));
        var next = completed(runner.run("writer", List.of(user("second")), options));
        assertEquals("first", next.finalOutput().asText());
        assertEquals(2, next.newItems().size());
        assertEquals(4, session.snapshot().items().size());
    }

    @Test void stopsRetryingAfterAProvisionalDelta() {
        var attempts = new AtomicInteger();
        Model model = new Model() {
            @Override public Response respond(Request request) { throw new AssertionError(); }
            @Override public Response stream(Request request, Consumer<String> delta) throws IOException {
                attempts.incrementAndGet();
                delta.accept("partial");
                throw new IOException("private provider detail");
            }
        };
        var runner = new Runner(List.of(Agent.builder("writer").model(model).build()), null, null,
                new Runner.Retry(3, e -> true), null);
        var failure = assertThrows(RunException.class, () -> runner.run("writer", List.of(user("write")),
                new Runner.Options(1, null, null, e -> {})));
        assertEquals(RunException.Kind.MODEL, failure.kind());
        assertFalse(failure.getMessage().contains("private provider detail"));
        assertEquals(1, attempts.get());
    }
}
