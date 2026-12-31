package io.agenticbox.runner;

import static io.agenticbox.Agent.json;
import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.of;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.lifecycle.AgentHookEvents;
import io.agenticbox.lifecycle.RunHookEvents;
import io.agenticbox.tools.hosted.RunContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Verifies lifecycle hooks fire during a run on both the runner ({@code RunHooks}) and the agent
 * ({@code AgentHooks}), mirroring the TypeScript {@code Runner extends RunHooks} /
 * {@code Agent extends AgentHooks} wiring.
 */
class LifecycleHooksTest {

    @Test
    void toolRunEmitsStartAndEndHooksOnRunnerAndAgent() {
        var runnerEvents = new ArrayList<String>();
        var agentEvents = new ArrayList<String>();
        var seenContexts = new ArrayList<RunContext>();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("measure", "measure", Agent.objectSchema()),
                        (context, args) -> json(7)))
                .model(request -> request.history().size() == 1
                        ? of(call("call-1", "measure", json(Map.of())))
                        : text("done"))
                .build();
        var runner = new Runner(List.of(agent));
        runner.on(RunHookEvents.AGENT_START, args -> {
            runnerEvents.add("start");
            seenContexts.add((RunContext) args[0]);
            assertInstanceOf(Agent.class, args[1]);
            assertEquals(1, ((List<?>) args[2]).size());
        });
        runner.on(RunHookEvents.AGENT_TOOL_START, args -> {
            runnerEvents.add("tool_start:" + args[3]);
            seenContexts.add((RunContext) args[0]);
            assertSame(agent, args[1]);
            assertEquals("measure", ((Agent.Tool) args[2]).spec().name());
        });
        runner.on(RunHookEvents.AGENT_TOOL_END, args -> {
            runnerEvents.add("tool_end:" + args[3] + ":" + args[4]);
            assertEquals("7", args[3]);
        });
        runner.on(RunHookEvents.AGENT_END, args -> {
            runnerEvents.add("end");
            assertSame(agent, args[1]);
            assertEquals("done", args[2]);
        });
        agent.on(AgentHookEvents.AGENT_START, args -> agentEvents.add("start"));
        agent.on(AgentHookEvents.AGENT_TOOL_START, args -> agentEvents.add("tool_start:" + args[2]));
        agent.on(AgentHookEvents.AGENT_TOOL_END, args ->
                agentEvents.add("tool_end:" + args[2] + ":" + args[3]));
        agent.on(AgentHookEvents.AGENT_END, args -> {
            agentEvents.add("end");
            assertEquals("done", args[1]);
        });

        var completed = assertInstanceOf(Runner.Completed.class,
                runner.run("writer", "go"));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals(List.of("start", "tool_start:call-1", "tool_end:7:call-1", "end"), runnerEvents);
        assertEquals(List.of("start", "tool_start:call-1", "tool_end:7:call-1", "end"), agentEvents);
        assertEquals(2, seenContexts.size());
        assertEquals("writer", seenContexts.get(0).agent());
        assertTrue(seenContexts.get(0).hasRunId());
    }

    @Test
    void handoffEmitsHandoffHooksWithBothAgents() {
        var runnerEvents = new ArrayList<Object[]>();
        var agentEvents = new ArrayList<Object[]>();
        var special = Agent.builder("specialist")
                .model(request -> text("specialist answer"))
                .build();
        var handoffAgent = Agent.builder("coordinator")
                .action(new Agent.Handoff("specialist", "specialist", "specialist"))
                .model(request -> request.history().size() == 1
                        ? of(call("h-1", "specialist", json(Map.of())))
                        : text("unused"))
                .build();
        handoffAgent.on(AgentHookEvents.AGENT_HANDOFF, args -> agentEvents.add(args));
        var runner = new Runner(List.of(handoffAgent, special));
        runner.on(RunHookEvents.AGENT_HANDOFF, args -> runnerEvents.add(args));

        var completed = assertInstanceOf(Runner.Completed.class,
                runner.run("coordinator", "go"));

        assertEquals("specialist answer", completed.finalOutput().asText());
        assertEquals(1, runnerEvents.size());
        assertSame(handoffAgent, runnerEvents.get(0)[1]);
        assertSame(special, runnerEvents.get(0)[2]);
        assertEquals(1, agentEvents.size());
        assertSame(special, agentEvents.get(0)[1]);
    }

    @Test
    void nestedAgentToolEmitsAgentStartAndEndForTheNestedAgent() {
        var nestedAgent = Agent.builder("inner")
                .model(request -> text("inner done"))
                .build();
        var outer = Agent.builder("outer")
                .action(nestedAgent.asTool())
                .model(request -> request.history().size() == 1
                        ? of(call("n-1", "inner", json(Map.of("input", "hello"))))
                        : text("outer:" + request.history().get(2).data().asText()))
                .build();
        var innerStarts = new AtomicInteger();
        var innerEnds = new AtomicInteger();
        nestedAgent.on(AgentHookEvents.AGENT_START, args -> innerStarts.incrementAndGet());
        nestedAgent.on(AgentHookEvents.AGENT_END, args -> {
            innerEnds.incrementAndGet();
            assertEquals("inner done", args[1]);
        });
        var runner = new Runner(List.of(outer, nestedAgent));

        assertInstanceOf(Runner.Completed.class, runner.run("outer", "go"));
        assertEquals(1, innerStarts.get());
        assertEquals(1, innerEnds.get());
    }
}
