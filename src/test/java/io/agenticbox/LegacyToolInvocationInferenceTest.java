package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins the legacy half of the tool-invocation ledger: a checkpoint written before the ledger existed
 * carries no completion record, so a resumed run infers it from the pending call's own generated items,
 * exactly as the reference's {@code rebuildLegacyCompletedToolInvocations} does below schema 1.18.
 */
class LegacyToolInvocationInferenceTest {

    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();

        @Override public void save(String token, String json) { entries.put(token, json); }

        @Override public String take(String token) { return entries.remove(token); }

        /** Rewrites a stored checkpoint the way a pre-ledger writer would have produced it. */
        void downgrade(String token) {
            String json = entries.get(token);
            String current = "\"$schemaVersion\":\"" + io.agenticbox.state.RunStateSchema.CURRENT_SCHEMA_VERSION + "\"";
            String legacy = "\"$schemaVersion\":\"" + "1.17" + "\"";
            entries.put(token, json
                    .replace(current, legacy)
                    .replaceAll(",\"completedToolInvocations\":\\[[^\\]]*\\]", "")
                    .replaceAll(",\"ambiguousToolInvocationCallIds\":\\[[^\\]]*\\]", ""));
            if (entries.get(token).contains("completedToolInvocations")
                    || entries.get(token).contains(current)) {
                throw new IllegalStateException("checkpoint was not downgraded: " + entries.get(token));
            }
        }
    }

    private static Model.Response calls(String callId, int value) {
        return new Model.Response(List.of(call(callId, "write", Agent.json(Map.of("value", value)))),
                new Model.Usage(1, 1, 1), "resp-" + callId, "req-" + callId, null, null);
    }

    private static Agent agent(AtomicInteger first, AtomicInteger second, AtomicInteger modelCalls) {
        return Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("write", "write", Agent.objectSchema()),
                        (context, arguments) -> {
                            if (arguments.get("value").asInt() == 1) first.incrementAndGet();
                            else second.incrementAndGet();
                            return Agent.json("written");
                        },
                        (context, arguments) -> true, null, null, null))
                .model(request -> switch (modelCalls.incrementAndGet()) {
                    case 1 -> calls("call-1", 1);
                    case 2 -> calls("call-2", 2);
                    case 3 -> calls("call-1", 1);
                    default -> Model.Response.text("done");
                })
                .build();
    }

    @Test
    void aPreLedgerCheckpointStillReplaysWhatItsHistoryProves() {
        var first = new AtomicInteger();
        var second = new AtomicInteger();
        var modelCalls = new AtomicInteger();
        var store = new Store();
        var runner = new Runner(List.of(agent(first, second, modelCalls)), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("legacy-inference", store)).build());

        var parked = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        var secondPause = assertInstanceOf(Runner.Paused.class,
                runner.resume(parked.checkpoint(), Runner.ApprovalDecision.once(true)));
        // The checkpoint that records call-1's committed output is rewritten as its pre-ledger shape.
        store.downgrade(secondPause.checkpoint());

        assertInstanceOf(Runner.Completed.class,
                runner.resume(secondPause.checkpoint(), Runner.ApprovalDecision.once(true)));

        assertEquals(1, first.get(), "history proves call-1 ran, so its repeated call id is replayed");
        assertEquals(1, second.get(), "the other call id still runs once");
    }

    @Test
    void aPreLedgerCheckpointWithoutACommittedOutputStillExecutes() {
        var first = new AtomicInteger();
        var second = new AtomicInteger();
        var modelCalls = new AtomicInteger();
        var store = new Store();
        var runner = new Runner(List.of(agent(first, second, modelCalls)), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("legacy-empty", store)).build());

        var parked = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        store.downgrade(parked.checkpoint());

        var secondPause = assertInstanceOf(Runner.Paused.class,
                runner.resume(parked.checkpoint(), Runner.ApprovalDecision.once(true)));
        assertInstanceOf(Runner.Completed.class,
                runner.resume(secondPause.checkpoint(), Runner.ApprovalDecision.once(true)));

        assertEquals(1, first.get(), "nothing committed before the interruption, so call-1 runs here");
        assertEquals(1, second.get());
    }
}
