package io.agenticbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static io.agenticbox.Model.Item.user;
import static org.junit.jupiter.api.Assertions.*;

class RunStateRecoveryTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectNode EMPTY = (ObjectNode) Agent.objectSchema().deepCopy();

    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();
        @Override public void save(String token, String json) { entries.put(token, json); }
        @Override public String take(String token) { return entries.remove(token); }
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
                new Runner.DurableApprovals("state-test", store));
        var session = new Session.Memory();
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer",
                List.of(user("write")), new Runner.Options(3, session, null, null)));
        return new Fixture(runner, store, session, executions, paused);
    }

    private static ObjectNode checkpoint(Fixture fixture) throws Exception {
        return (ObjectNode) JSON.readTree(fixture.store.entries.get(fixture.paused.checkpoint()));
    }

    private static void installPendingAppend(Fixture fixture) throws Exception {
        var root = checkpoint(fixture);
        var pending = root.putObject("pendingSessionWrite");
        pending.put("phase", "append_ready");
        pending.put("sessionId", fixture.session.id());
        pending.put("alreadyPersistedCount", 0);
        pending.put("persistedItemCount", 2);
        pending.put("reasoningItemIdPolicy", "preserve");
        pending.putArray("beforeItems");
        pending.set("comparableAppendItems", root.get("newItems").deepCopy());
        root.put("currentTurnPersistedItemCount", 0);
        fixture.store.entries.put(fixture.paused.checkpoint(), JSON.writeValueAsString(root));
    }

    @Test void checkpointUsesVersionedJavaEnvelopeAndInterruptionStep() throws Exception {
        var fixture = fixture();
        var root = checkpoint(fixture);
        assertEquals("1.28", root.get("$schemaVersion").asText());
        assertEquals("agentic-java-v1", root.get("dialect").asText());
        assertEquals("next_step_interruption", root.get("currentStepType").asText());
        assertEquals(0, root.get("currentTurnPersistedItemCount").asInt());
        assertEquals("state-test", root.get("configurationId").asText());
        assertTrue(root.has("approvalRecords") || root.has("approvals"));
    }

    @Test void committedAppendAfterAckLossIsNotDuplicated() throws Exception {
        var fixture = fixture();
        installPendingAppend(fixture);
        assertTrue(fixture.session.append(0, List.of(user("write"), fixture.paused.call())));

        var completed = assertInstanceOf(Runner.Completed.class, fixture.runner.resume(
                fixture.paused.checkpoint(), true, fixture.session, null, null));
        assertEquals("finished", completed.finalOutput().asText());
        assertEquals(1, fixture.executions.get());
        assertEquals(completed.newItems(), fixture.session.getItems());
        assertEquals(4, fixture.session.getItems().size());
        assertEquals(2, fixture.session.snapshot().revision());
    }

    @Test void uncommittedPreparedAppendIsReplayedOnce() throws Exception {
        var fixture = fixture();
        installPendingAppend(fixture);

        var completed = assertInstanceOf(Runner.Completed.class, fixture.runner.resume(
                fixture.paused.checkpoint(), true, fixture.session, null, null));
        assertEquals("finished", completed.finalOutput().asText());
        assertEquals(1, fixture.executions.get());
        assertEquals(completed.newItems(), fixture.session.getItems());
        assertEquals(4, fixture.session.getItems().size());
        assertEquals(2, fixture.session.snapshot().revision());
    }

    @Test void changedHistoryBlocksRecoveryBeforeToolExecution() throws Exception {
        var fixture = fixture();
        installPendingAppend(fixture);
        fixture.session.append(0, List.of(user("concurrent")));

        var failure = assertThrows(RunException.class, () -> fixture.runner.resume(
                fixture.paused.checkpoint(), true, fixture.session, null, null));
        assertEquals(RunException.Kind.SESSION_CONFLICT, failure.kind());
        assertEquals(0, fixture.executions.get());
        assertEquals(1, fixture.session.getItems().size());
    }

    @Test void missingOrUnsupportedSchemaVersionInvalidatesCheckpoint() throws Exception {
        for (boolean unsupported : List.of(false, true)) {
            var fixture = fixture();
            var root = checkpoint(fixture);
            if (unsupported) root.put("$schemaVersion", "99.0");
            else root.remove("$schemaVersion");
            fixture.store.entries.put(fixture.paused.checkpoint(), JSON.writeValueAsString(root));

            var failure = assertThrows(RunException.class, () -> fixture.runner.resume(
                    fixture.paused.checkpoint(), true, fixture.session, null, null));
            assertEquals(RunException.Kind.CHECKPOINT, failure.kind());
        }
    }

    @Test void malformedPendingItemRangeInvalidatesCheckpointBeforeExecution() throws Exception {        var fixture = fixture();
        var root = checkpoint(fixture);
        var pending = root.putObject("pendingSessionWrite");
        pending.put("phase", "append_ready");
        pending.put("sessionId", fixture.session.id());
        pending.put("alreadyPersistedCount", 0);
        pending.put("persistedItemCount", 99);
        pending.putArray("beforeItems");
        pending.set("comparableAppendItems", root.get("newItems").deepCopy());
        fixture.store.entries.put(fixture.paused.checkpoint(), JSON.writeValueAsString(root));

        var failure = assertThrows(RunException.class, () -> fixture.runner.resume(
                fixture.paused.checkpoint(), true, fixture.session, null, null));
        assertEquals(RunException.Kind.CHECKPOINT, failure.kind());
        assertEquals(0, fixture.executions.get());
    }

    @Test void malformedBlockedSessionBoundaryInvalidatesCheckpointBeforeExecution() throws Exception {
        for (int index : List.of(-1, 99)) {
            var fixture = fixture();
            var root = checkpoint(fixture);
            root.put("blockedSessionStartIndex", index);
            fixture.store.entries.put(fixture.paused.checkpoint(), JSON.writeValueAsString(root));

            var failure = assertThrows(RunException.class, () -> fixture.runner.resume(
                    fixture.paused.checkpoint(), true, fixture.session, null, null));
            assertEquals(RunException.Kind.CHECKPOINT, failure.kind());
            assertEquals(0, fixture.executions.get());
        }
    }

    @Test void pendingAppendAlongsideAStatefulResponseIdInvalidatesCheckpoint() throws Exception {
        var fixture = fixture();
        installPendingAppend(fixture);
        var root = checkpoint(fixture);
        root.put("previousResponseId", "resp-1");
        fixture.store.entries.put(fixture.paused.checkpoint(), JSON.writeValueAsString(root));

        // The reference reports a structurally invalid pending write as a user error, so the precise
        // message survives instead of collapsing into a generic checkpoint failure.
        var failure = assertThrows(io.agenticbox.error.UserError.class, () -> fixture.runner.resume(
                fixture.paused.checkpoint(), true, fixture.session, null, null));
        assertEquals("RunState pending Session write is invalid.", failure.getMessage());
        assertEquals(0, fixture.executions.get());
    }

    @Test void pendingAppendMustAgreeWithThePersistedItemCount() throws Exception {
        var fixture = fixture();
        installPendingAppend(fixture);
        var root = checkpoint(fixture);
        root.put("currentTurnPersistedItemCount", 1);
        fixture.store.entries.put(fixture.paused.checkpoint(), JSON.writeValueAsString(root));

        var failure = assertThrows(io.agenticbox.error.UserError.class, () -> fixture.runner.resume(
                fixture.paused.checkpoint(), true, fixture.session, null, null));
        assertEquals("RunState pending Session write is invalid.", failure.getMessage());
        assertEquals(0, fixture.executions.get());
    }
}
