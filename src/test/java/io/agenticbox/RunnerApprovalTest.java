package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RunnerApprovalTest {
    private static final Model.ToolSpec REVIEW =
            new Model.ToolSpec("review", "review", Agent.objectSchema());
    private static final Model.ToolSpec OTHER =
            new Model.ToolSpec("other", "other", Agent.objectSchema());

    private static Agent.Tool approvingTool(Model.ToolSpec spec, AtomicInteger executions) {
        return new Agent.Tool(spec, (context, arguments) -> {
            executions.incrementAndGet();
            return Agent.json("ok");
        }, (context, arguments) -> true, null, null, null);
    }

    @Test
    void alwaysApproveAppliesToLaterCallsForSameAgentAndTool() {
        var executions = new AtomicInteger();
        var requests = new AtomicInteger();
        var agent = Agent.builder("writer")
                .model(request -> requests.incrementAndGet() == 1
                        ? new Model.Response(List.of(call("c1", "review", Agent.objectSchema()),
                                call("c2", "review", Agent.objectSchema())), new Model.Usage(1, 0, 0))
                        : text("done"))
                .action(approvingTool(REVIEW, executions))
                .build();
        var runner = new Runner(List.of(agent));
        var first = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        var completed = assertInstanceOf(Runner.Completed.class,
                runner.resume(first.checkpoint(), Runner.ApprovalDecision.alwaysApprove()));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals(2, executions.get());
        assertEquals(2, requests.get());
    }

    @Test
    void perCallApprovalDoesNotBecomeSticky() {
        var executions = new AtomicInteger();
        var requests = new AtomicInteger();
        var agent = Agent.builder("writer")
                .model(request -> requests.incrementAndGet() == 1
                        ? new Model.Response(List.of(call("c1", "review", Agent.objectSchema()),
                                call("c2", "review", Agent.objectSchema())), new Model.Usage(1, 0, 0))
                        : text("done"))
                .action(approvingTool(REVIEW, executions))
                .build();
        var runner = new Runner(List.of(agent));
        var first = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        var second = assertInstanceOf(Runner.Paused.class,
                runner.resume(first.checkpoint(), true));
        assertEquals("c2", second.call().id());
        assertInstanceOf(Runner.Completed.class, runner.resume(second.checkpoint(), false));
        assertEquals(1, executions.get());
    }

    @Test
    void stickyRejectionUsesCustomMessageForEveryCall() {
        var executions = new AtomicInteger();
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .model(request -> {
                    requests.add(request);
                    return requests.size() == 1
                            ? new Model.Response(List.of(call("c1", "review", Agent.objectSchema()),
                                    call("c2", "review", Agent.objectSchema())), new Model.Usage(1, 0, 0))
                            : text("done");
                })
                .action(approvingTool(REVIEW, executions))
                .build();
        var runner = new Runner(List.of(agent));
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));

        assertInstanceOf(Runner.Completed.class, runner.resume(paused.checkpoint(),
                Runner.ApprovalDecision.reject("blocked by policy", true)));

        assertEquals(0, executions.get());
        var results = requests.get(1).history().stream()
                .filter(item -> item.kind() == Model.Kind.TOOL_RESULT).toList();
        assertEquals(2, results.size());
        assertTrue(results.stream().allMatch(item ->
                "blocked by policy".equals(item.data().get("error").asText())));
    }

    @Test
    void stickyApprovalSurvivesDurableCheckpointRestore() {
        var reviewExecutions = new AtomicInteger();
        var otherExecutions = new AtomicInteger();
        var requests = new AtomicInteger();
        var agent = Agent.builder("writer")
                .model(request -> switch (requests.incrementAndGet()) {
                    case 1 -> Model.Response.of(call("c1", "review", Agent.objectSchema()));
                    case 2 -> Model.Response.of(call("c2", "other", Agent.objectSchema()));
                    case 3 -> Model.Response.of(call("c3", "review", Agent.objectSchema()));
                    default -> text("done");
                })
                .action(approvingTool(REVIEW, reviewExecutions))
                .action(approvingTool(OTHER, otherExecutions))
                .build();
        var durable = new Runner.DurableApprovals("approval-store-test", new CheckpointStore.Memory());
        var firstRunner = new Runner(List.of(agent), null, null, new Runner.Retry(1, e -> false), null, durable);
        var first = assertInstanceOf(Runner.Paused.class, firstRunner.run("writer", "start"));
        var second = assertInstanceOf(Runner.Paused.class,
                firstRunner.resume(first.checkpoint(), Runner.ApprovalDecision.alwaysApprove(),
                        null, null, null));

        var secondRunner = new Runner(List.of(agent), null, null,
                new Runner.Retry(1, e -> false), null, durable);
        var completed = assertInstanceOf(Runner.Completed.class,
                secondRunner.resume(second.checkpoint(), true, null, null, null));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals(2, reviewExecutions.get());
        assertEquals(1, otherExecutions.get());
        assertEquals(4, requests.get());
    }
}
