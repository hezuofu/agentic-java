package io.agenticbox.runner;

import static io.agenticbox.Model.Item.user;
import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.CheckpointStore;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.Session;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * A restored {@code blocked_append} transaction flushes through the operation log and the runner
 * then verifies the session really ends with the suffix that turn owns — the guard that stops an
 * accepted turn from rewriting history a projecting session stored differently.
 */
class BlockedAppendAuthorityTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectNode EMPTY = (ObjectNode) Agent.objectSchema().deepCopy();

    @Test
    void blockedAppendFlushesOnceAndVerifiesTheSuffix() throws Exception {
        var fixture = fixture();
        // The transaction owns item 1 and persists up to it, so the verified suffix is exactly the
        // item the append just stored.
        installTransaction(fixture, 1, 2, List.of(1), List.of());
        var completed = assertInstanceOf(Runner.Completed.class, fixture.runner.resume(
                fixture.paused.checkpoint(), true, fixture.session, null, null));

        assertEquals("finished", completed.finalOutput().asText());
        assertTrue(fixture.executions.get() >= 1);
    }

    @Test
    void suffixThatDoesNotMatchRefusesTheResume() throws Exception {
        var fixture = fixture();
        // The transaction claims to own the turn's input row while deferring the call it stored, so
        // the session cannot end with the suffix that row would project.
        installTransaction(fixture, 0, 2, List.of(1), List.of(1));
        var failure = assertThrows(UserError.class, () -> fixture.runner.resume(
                fixture.paused.checkpoint(), true, fixture.session, null, null));

        assertEquals("Session history suffix no longer matches the transaction precondition.",
                failure.getMessage());
    }

    private record Fixture(Runner runner, Store store, Session.Memory session,
                           AtomicInteger executions, Runner.Paused paused) {}

    private static Fixture fixture() {
        var executions = new AtomicInteger();
        var tool = new Agent.Tool(new Model.ToolSpec("work", "work", Agent.objectSchema()),
                (context, args) -> Agent.json(executions.incrementAndGet()),
                (context, args) -> true, null, null, null);
        var model = (Model) request -> request.history().stream()
                .anyMatch(item -> item.kind() == Model.Kind.TOOL_RESULT)
                ? Model.Response.text("finished")
                : Model.Response.of(Model.Response.call("call-1", "work", EMPTY));
        var agent = Agent.builder("writer").model(model).action(tool).build();
        var store = new Store();
        var runner = new Runner(List.of(agent), null, null,
                new Runner.Retry(1, error -> false), null,
                new Runner.DurableApprovals("blocked-append", store));
        var session = new Session.Memory();
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer",
                List.of(user("write")), new Runner.Options(3, session, null, null)));
        return new Fixture(runner, store, session, executions, paused);
    }

    private static void installTransaction(Fixture fixture, int alreadyPersistedCount,
                                           int persistedItemCount, List<Integer> runItemIndexes,
                                           List<Integer> deferredItemIndexes) throws Exception {
        var root = (ObjectNode) JSON.readTree(
                fixture.store.entries.get(fixture.paused.checkpoint()));
        var transaction = root.putObject("historyTransaction");
        transaction.put("operationId", "op-1");
        transaction.put("transactionKind", "blocked_append");
        ArrayNode runItems = transaction.putArray("runItemIndexes");
        for (var index : runItemIndexes) runItems.add(index);
        transaction.putArray("replaceRunItemIndexes");
        transaction.put("alreadyPersistedCount", alreadyPersistedCount);
        transaction.put("persistedItemCount", persistedItemCount);
        ArrayNode deferred = transaction.putArray("deferredItemIndexes");
        for (var index : deferredItemIndexes) deferred.add(index);
        fixture.store.entries.put(fixture.paused.checkpoint(), JSON.writeValueAsString(root));
    }

    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();
        @Override public void save(String token, String json) { entries.put(token, json); }
        @Override public String take(String token) { return entries.remove(token); }
    }
}
