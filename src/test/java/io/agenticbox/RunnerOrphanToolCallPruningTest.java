package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Mirrors the pruning half of {@code prepareInput}: session rows whose tool call or result has no
 * partner are dropped from the model payload, while the caller's own input and callback-prepared
 * payloads are sent as given.
 */
class RunnerOrphanToolCallPruningTest {
    private static Model.Item call(String id, String name) {
        return new Model.Item(Model.Kind.TOOL_CALL, id, name, json(Map.of()));
    }

    private static Model.Item result(String id, String name) {
        return new Model.Item(Model.Kind.TOOL_RESULT, id, name, json("done"));
    }

    private static Runner runner(List<Model.Request> requests) {
        var agent = Agent.builder("writer").model(request -> {
            requests.add(request);
            return Model.Response.text("done");
        }).build();
        return new Runner(List.of(agent));
    }

    private static List<Model.Item> history(Model.Request request) {
        return request.history();
    }

    @Test
    void anUnansweredCallIsDroppedFromTheSessionHistory() {
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(
                Model.Item.user("earlier1"), call("c-orphan", "lookup")));

        assertInstanceOf(Runner.Completed.class,
                runner(requests).run("writer", List.of(Model.Item.user("now")),
                        new Runner.Options(10, session, null, null)));

        var sent = history(requests.get(0));
        assertEquals(2, sent.size(), "the dangling call is gone: " + sent);
        assertEquals("earlier1", sent.get(0).data().asText());
        assertEquals("now", sent.get(1).data().asText());
    }

    @Test
    void aResultWithoutItsCallSurvives() {
        // The reference prunes calls and program-owned rows only; a lone result is left for the
        // provider to judge, because a result can arrive before its call is persisted.
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(
                result("c-ghost", "lookup"), Model.Item.user("earlier")));

        assertInstanceOf(Runner.Completed.class,
                runner(requests).run("writer", List.of(Model.Item.user("now")),
                        new Runner.Options(10, session, null, null)));

        var sent = history(requests.get(0));
        assertEquals(3, sent.size(), "the lone result stays: " + sent);
        assertEquals(Model.Kind.TOOL_RESULT, sent.get(0).kind());
        assertEquals("earlier", sent.get(1).data().asText());
    }

    @Test
    void aMatchedPairSurvives() {
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(
                call("c1", "lookup"), result("c1", "lookup")));

        assertInstanceOf(Runner.Completed.class,
                runner(requests).run("writer", List.of(Model.Item.user("now")),
                        new Runner.Options(10, session, null, null)));

        var sent = history(requests.get(0));
        assertEquals(3, sent.size(), "a complete pair stays: " + sent);
        assertEquals(Model.Kind.TOOL_CALL, sent.get(0).kind());
        assertEquals(Model.Kind.TOOL_RESULT, sent.get(1).kind());
    }

    @Test
    void theCallersOwnInputIsNeverPruned() {
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(Model.Item.user("earlier")));

        assertInstanceOf(Runner.Completed.class, runner(requests).run("writer",
                List.of(Model.Item.user("now"), call("c-input", "lookup")),
                new Runner.Options(10, session, null, null)));

        var sent = history(requests.get(0));
        assertEquals(3, sent.size(), "only session rows are eligible: " + sent);
        assertEquals("c-input", sent.get(2).id());
    }

    @Test
    void aSessionInputCallbackOwnsThePayload() {
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(call("c-orphan", "lookup")));
        var combined = new ArrayList<Model.Item>();
        combined.add(Model.Item.user("earlier"));
        combined.add(call("c-orphan", "lookup"));

        assertInstanceOf(Runner.Completed.class, runner(requests).run("writer",
                List.of(Model.Item.user("now")),
                new Runner.Options(10, session, null, null, (history, input) -> combined)));

        var sent = history(requests.get(0));
        assertTrue(sent.stream().anyMatch(item -> "c-orphan".equals(item.id())),
                "the callback's payload is sent untouched: " + sent);
        assertFalse(sent.isEmpty());
    }
}
