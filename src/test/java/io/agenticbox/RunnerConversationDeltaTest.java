package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins what the runner puts on the wire for a server-managed conversation: with a caller-supplied
 * {@code conversationId} or {@code previousResponseId} the model receives only the delta each turn
 * adds, while an ordinary run keeps sending the local history in full.
 */
class RunnerConversationDeltaTest {

    private record Recorded(List<Model.Request> requests) {
        Model.Item onlyToolResult(Model.Request request) {
            assertEquals(1, request.history().size(), "the delta carries exactly the new tool result");
            return request.history().get(0);
        }
    }

    private static Recorded scriptedRun(Runner.Options options, List<Model.Request> captured,
                                        java.util.concurrent.atomic.AtomicInteger turns) {
        var tool = new Agent.Tool(new Model.ToolSpec("publish", "publish", Agent.objectSchema()),
                (ctx, args) -> json("published"));
        var agent = Agent.builder("writer").action(tool).model(request -> {
            captured.add(request);
            if (turns.getAndIncrement() == 0) {
                return new Model.Response(
                        List.of(Model.Response.call("c1", "publish", json(Map.of()))),
                        new Model.Usage(1, 5, 2), "resp-1", "req-1", null, null);
            }
            return Model.Response.text("done");
        }).build();
        var runner = new Runner(List.of(agent));
        assertInstanceOf(Runner.Completed.class, runner.run("writer", List.of(Model.Item.user("go")), options));
        return new Recorded(captured);
    }

    @Test
    void aConversationIdMakesTheModelReceiveOnlyTheTurnDelta() {
        var captured = new ArrayList<Model.Request>();
        var turns = new AtomicInteger();
        var recorded = scriptedRun(
                new Runner.Options(10, null, null, null, null, null, "conv-1"), captured, turns);

        assertEquals(2, recorded.requests().size());
        assertEquals(List.of(Model.Item.user("go")), recorded.requests().get(0).history(),
                "the first turn still sends its whole input");
        assertEquals("conv-1", recorded.requests().get(0).conversationId());
        assertNull(recorded.requests().get(0).previousResponseId(),
                "a conversation advances by conversation id, not by response id");

        var second = recorded.requests().get(1);
        assertEquals(Model.Kind.TOOL_RESULT, recorded.onlyToolResult(second).kind(),
                "the second turn sends only the tool result it produced");
        assertEquals("c1", second.history().get(0).id());
        assertEquals("conv-1", second.conversationId());
        assertNull(second.previousResponseId());
    }

    @Test
    void aSuppliedPreviousResponseIdStartsADeltaChainThatAdvancesWithTheResponseId() {
        var captured = new ArrayList<Model.Request>();
        var turns = new AtomicInteger();
        var recorded = scriptedRun(
                new Runner.Options(10, null, null, null, null, "resp-seed", null), captured, turns);

        assertEquals("resp-seed", recorded.requests().get(0).previousResponseId(),
                "the caller's chain seed reaches the model");
        assertEquals(List.of(Model.Item.user("go")), recorded.requests().get(0).history());

        var second = recorded.requests().get(1);
        assertEquals(Model.Kind.TOOL_RESULT, recorded.onlyToolResult(second).kind());
        assertEquals("resp-1", second.previousResponseId(),
                "the next turn chains the id of the response the tracker observed");
        assertNull(second.conversationId());
    }

    @Test
    void aResumedConversationKeepsItsIdAndStillSendsOnlyTheDelta() {
        var captured = new ArrayList<Model.Request>();
        var turns = new AtomicInteger();
        var store = new java.util.concurrent.ConcurrentHashMap<String, String>();
        var tool = new Agent.Tool(new Model.ToolSpec("publish", "publish", Agent.objectSchema()),
                (ctx, args) -> json("published"), (ctx, args) -> true, null, null, null);
        var agent = Agent.builder("writer").action(tool).model(request -> {
            captured.add(request);
            if (turns.getAndIncrement() == 0) {
                return new Model.Response(
                        List.of(Model.Response.call("c1", "publish", json(Map.of()))),
                        new Model.Usage(1, 5, 2), "resp-1", "req-1", null, null);
            }
            return Model.Response.text("done");
        }).build();
        var runner = new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("conversation-delta", new CheckpointStore() {
                    @Override public void save(String token, String command) { store.put(token, command); }
                    @Override public String take(String token) { return store.remove(token); }
                }))
                .build());

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer",
                List.of(Model.Item.user("go")),
                new Runner.Options(10, null, null, null, null, null, "conv-1")));
        assertInstanceOf(Runner.Completed.class, runner.resume(paused.checkpoint(), true));

        assertEquals(2, captured.size());
        var resumedRequest = captured.get(1);
        assertEquals("conv-1", resumedRequest.conversationId(),
                "the resumed run keeps the conversation it was checkpointed with");
        assertEquals(Model.Kind.TOOL_RESULT, new Recorded(captured).onlyToolResult(resumedRequest).kind(),
                "the resumed turn sends only the approved tool result, not the whole history");
    }

    @Test
    void withoutAContinuationOwnerTheModelReceivesTheFullLocalHistory() {
        var captured = new ArrayList<Model.Request>();
        var turns = new AtomicInteger();
        var recorded = scriptedRun(Runner.Options.defaults(), captured, turns);

        var second = recorded.requests().get(1);
        assertEquals(3, second.history().size(),
                "a local run resends the input, the call and its result");
        assertEquals(Model.Kind.USER, second.history().get(0).kind());
        assertEquals(Model.Kind.TOOL_CALL, second.history().get(1).kind());
        assertEquals(Model.Kind.TOOL_RESULT, second.history().get(2).kind());
        // Without a caller-supplied conversationId/previousResponseId the reference never records the
        // response id, so a third-party adapter cannot mistake this run for a server-managed one.
        assertNull(second.previousResponseId(),
                "a plain local run does not advertise the previous response id");
        assertNull(second.conversationId());
    }
}
