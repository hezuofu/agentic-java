package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.error.ModelBehaviorException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ApprovalInvocationBindingTest {
    private static final Model.ToolSpec REVIEW =
            new Model.ToolSpec("review", "review", Agent.objectSchema());

    @Test
    void approvedCallIdCannotBeReusedForDifferentArgumentsAfterRestore() {
        var executions = new AtomicInteger();
        var modelCalls = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(REVIEW,
                        (context, arguments) -> {
                            executions.incrementAndGet();
                            return Agent.json("ok");
                        },
                        (context, arguments) -> true, null, null, null))
                .model(request -> {
                    if (modelCalls.incrementAndGet() <= 2) {
                        var value = modelCalls.get() == 1 ? 1 : 2;
                        return Model.Response.of(call("same-call", "review",
                                Agent.json(Map.of("value", value))));
                    }
                    return Model.Response.text("done");
                })
                .build();
        var durable = new Runner.DurableApprovals("approval-binding", new CheckpointStore.Memory());
        var first = new Runner(List.of(agent), null, null,
                new Runner.Retry(1, error -> false), null, durable);

        var paused = assertInstanceOf(Runner.Paused.class, first.run("writer", "start"));

        var second = new Runner(List.of(agent), null, null,
                new Runner.Retry(1, error -> false), null, durable);
        var failure = assertThrows(ModelBehaviorException.class,
                () -> second.resume(paused.checkpoint(), true, null, null, null));

        assertTrue(failure.getMessage().contains("different invocation"));
        assertEquals(1, executions.get(), "changed invocation must not reach the handler");
    }
}
