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
 * Pins the durable half of {@link io.agenticbox.state.ToolInvocationLedger}: a checkpoint records which
 * tool invocations already committed, so a resumed run replays their results instead of executing the
 * same call id a second time.
 */
class ToolInvocationResumeReplayTest {

    private static final class Store implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();

        @Override public void save(String token, String json) { entries.put(token, json); }

        @Override public String take(String token) { return entries.remove(token); }
    }

    private static Model.Response calls(String callId, int value) {
        return new Model.Response(List.of(call(callId, "write", Agent.json(Map.of("value", value)))),
                new Model.Usage(1, 1, 1), "resp-" + callId, "req-" + callId, null, null);
    }

    private static Runner runner(Agent agent) {
        return new Runner(List.of(agent), Runner.Config.builder()
                .durable(new Runner.DurableApprovals("replay-resume", new Store()))
                .build());
    }

    @Test
    void aCheckpointedCommitReplaysInsteadOfExecutingAgainAfterResume() {
        var executions = new ConcurrentHashMap<Integer, AtomicInteger>();
        var modelCalls = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("write", "write", Agent.objectSchema()),
                        (context, arguments) -> {
                            executions.computeIfAbsent(arguments.get("value").asInt(),
                                    key -> new AtomicInteger()).incrementAndGet();
                            return Agent.json("written");
                        },
                        (context, arguments) -> true, null, null, null))
                .model(request -> switch (modelCalls.incrementAndGet()) {
                    case 1 -> calls("call-1", 1);
                    case 2 -> calls("call-2", 2);
                    // The model repeats the first invocation verbatim in a later turn of the resumed run.
                    case 3 -> calls("call-1", 1);
                    default -> Model.Response.text("done");
                })
                .build();
        var runner = runner(agent);

        // Turn 1 parks on an approval for call-1, so nothing has committed yet.
        var first = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", "start"));
        // Approving executes call-1; the next turn parks on call-2, which checkpoints the completion.
        var second = assertInstanceOf(Runner.Paused.class,
                runner.resume(first.checkpoint(), Runner.ApprovalDecision.once(true)));
        // Resuming once more reaches the repeated call-1, which must be replayed from the checkpoint.
        assertInstanceOf(Runner.Completed.class,
                runner.resume(second.checkpoint(), Runner.ApprovalDecision.once(true)));

        assertEquals(1, executions.getOrDefault(1, new AtomicInteger()).get(),
                "the call id committed before the checkpoint must not run its effect twice");
        assertEquals(1, executions.getOrDefault(2, new AtomicInteger()).get(),
                "the later call id still executes exactly once");
    }

    @Test
    void aCheckpointWithoutCompletionsRestoresNothing() {
        var executions = new AtomicInteger();
        var modelCalls = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("write", "write", Agent.objectSchema()),
                        (context, arguments) -> {
                            executions.incrementAndGet();
                            return Agent.json("written");
                        },
                        (context, arguments) -> true, null, null, null))
                .model(request -> switch (modelCalls.incrementAndGet()) {
                    case 1 -> calls("call-1", 1);
                    case 2 -> calls("call-2", 2);
                    default -> Model.Response.text("done");
                })
                .build();

        var runner = runner(agent);
        var first = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        // call-2 also needs an approval, so the run parks once more before finishing.
        var second = assertInstanceOf(Runner.Paused.class,
                runner.resume(first.checkpoint(), Runner.ApprovalDecision.once(true)));
        assertInstanceOf(Runner.Completed.class,
                runner.resume(second.checkpoint(), Runner.ApprovalDecision.once(true)));

        assertEquals(2, executions.get(), "both call ids execute once across the interruption");
    }
}
