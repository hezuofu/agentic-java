package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import io.agenticbox.runner.ToolNameCollisionPolicy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** The run config's collision policy has to reach the model request adapters report through. */
class RunnerToolNameCollisionPolicyTest {
    private static final Model.ToolSpec SPEC =
            new Model.ToolSpec("work", "work", Agent.objectSchema());

    private static Agent agent(AtomicReference<Model.Request> seen) {
        var tool = new Agent.Tool(SPEC, (context, input) -> Agent.json("tool output"),
                null, null, null, null, null);
        return Agent.builder("writer").action(tool).model(request -> {
            seen.set(request);
            return Model.Response.text("done");
        }).build();
    }

    @Test
    void theDefaultRequestWarns() {
        var seen = new AtomicReference<Model.Request>();
        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent(seen))).run("writer", "start"));

        assertEquals(ToolNameCollisionPolicy.WARN, seen.get().toolNameCollisionPolicy());
    }

    @Test
    void theConfiguredPolicyReachesTheRequest() {
        var seen = new AtomicReference<Model.Request>();
        var runner = new Runner(List.of(agent(seen)), Runner.Config.builder()
                .toolNameCollisionPolicy(ToolNameCollisionPolicy.ERROR)
                .build());

        assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals(ToolNameCollisionPolicy.ERROR, seen.get().toolNameCollisionPolicy());
    }

    @Test
    void aRequestBuiltWithoutAPolicyStillWarns() {
        // The short constructors keep the reference default rather than throwing on a null.
        var request = new Model.Request("writer", null, List.of(Model.Item.user("hi")), List.of(),
                Agent.json(Map.of()), null, new io.agenticbox.Cancellation());

        assertEquals(ToolNameCollisionPolicy.WARN, request.toolNameCollisionPolicy());
    }
}
