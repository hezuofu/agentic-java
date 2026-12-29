package io.agenticbox;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ActionEnablementTest {
    private static final Model.ToolSpec HANDOFF =
            new Model.ToolSpec("transfer", "transfer", Agent.objectSchema());
    private static final Model.ToolSpec AGENT_TOOL =
            new Model.ToolSpec("specialist", "specialist", Agent.objectSchema());

    @Test
    void disabledHandoffAndAgentToolAreOmittedFromModelTools() {
        var policyCalls = new AtomicInteger();
        var seenTools = new AtomicReference<List<String>>();
        var target = Agent.builder("target")
                .model(request -> Model.Response.text("target done"))
                .build();
        var agent = Agent.builder("writer")
                .action(new Agent.Handoff(HANDOFF, "target", null, null, context -> {
                    policyCalls.incrementAndGet();
                    return false;
                }))
                .action(new Agent.AgentTool(AGENT_TOOL, "target", null, context -> {
                    policyCalls.incrementAndGet();
                    return false;
                }))
                .model(request -> {
                    seenTools.set(request.tools().stream().map(Model.ToolSpec::name).toList());
                    return Model.Response.text("done");
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent, target)).run("writer", "start"));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals(List.of(), seenTools.get());
        assertEquals(2, policyCalls.get());
    }

    @Test
    void enabledHandoffAndAgentToolRemainVisible() {
        var seenTools = new AtomicReference<List<String>>();
        var target = Agent.builder("target")
                .model(request -> Model.Response.text("target done"))
                .build();
        var agent = Agent.builder("writer")
                .action(new Agent.Handoff(HANDOFF, "target", null, null, context -> true))
                .action(new Agent.AgentTool(AGENT_TOOL, "target", null, context -> true))
                .model(request -> {
                    seenTools.set(request.tools().stream().map(Model.ToolSpec::name).toList());
                    return Model.Response.text("done");
                })
                .build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent, target)).run("writer", "start"));

        assertEquals(List.of("transfer", "specialist"), seenTools.get());
    }
}
