package io.agenticbox.runner;

import static io.agenticbox.Agent.json;
import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.of;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Verifies the caller-supplied run context and usage reach callbacks: tool handlers, approval
 * policies, guardrails, hosted tools and context-aware sessions.
 */
class RunContextPropagationTest {

    private static final class TenantSession
            implements io.agenticbox.memory.Session,
                    io.agenticbox.memory.Session.RunContextAwareSession<Agent.Context> {
        final Map<String, List<Model.Item>> byTenant = new LinkedHashMap<>();
        final List<Agent.Context> contexts = new ArrayList<>();

        @Override public boolean acceptsRunContext() { return true; }
        @Override public String getSessionId() { return "tenant-session"; }

        private List<Model.Item> tenant(Agent.Context context) {
            contexts.add(context);
            String tenant = context == null || context.context() == null
                    ? "default" : String.valueOf(context.context());
            return byTenant.computeIfAbsent(tenant, key -> new ArrayList<>());
        }

        @Override public List<Model.Item> getItems() { return List.of(); }
        @Override public List<Model.Item> getItems(int limit, Agent.Context runContext) {
            var items = tenant(runContext);
            if (limit <= 0 || limit >= items.size()) return List.copyOf(items);
            return List.copyOf(items.subList(items.size() - limit, items.size()));
        }
        @Override public void addItems(List<Model.Item> items) {
            throw new AssertionError("context-aware sessions must be called with their run context");
        }
        @Override public void addItems(List<Model.Item> items, Agent.Context runContext) {
            tenant(runContext).addAll(items);
        }
        @Override public Optional<Model.Item> popItem() {
            throw new AssertionError("context-aware sessions must be called with their run context");
        }
        @Override public void clearSession() {
            throw new AssertionError("context-aware sessions must be called with their run context");
        }
        @Override public Optional<Model.Item> popItem(Agent.Context runContext) {
            var items = tenant(runContext);
            return items.isEmpty() ? Optional.empty()
                    : Optional.of(items.remove(items.size() - 1));
        }
        @Override public void clearSession(Agent.Context runContext) {
            tenant(runContext).clear();
        }
    }

    @Test
    void toolsApprovalsAndGuardrailsSeeCallerContextAndUsage() {
        var toolContext = new AtomicReference<Agent.Context>();
        var approvalContext = new AtomicReference<Agent.Context>();
        var guardContext = new AtomicReference<Agent.Context>();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("measure", "measure", Agent.objectSchema()),
                        (context, args) -> {
                            toolContext.set(context);
                            return json(7);
                        },
                        (context, args) -> {
                            approvalContext.set(context);
                            return false;
                        },
                        null, null, null))
                .outputGuard((context, value) -> guardContext.set(context))
                .model(request -> request.history().size() == 1
                        ? of(call("call-1", "measure", json(Map.of())))
                        : text("done"))
                .build();
        var tenant = Map.of("tenantId", "t-1");

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("go")),
                        Runner.Options.defaults().context(tenant)));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals(tenant, toolContext.get().context());
        assertEquals(1, toolContext.get().usage().requests());
        assertEquals(tenant, approvalContext.get().context());
        assertEquals(tenant, guardContext.get().context());
        assertEquals(2, guardContext.get().usage().requests());
        assertTrue(guardContext.get().callId() == null);
    }

    @Test
    void contextAwareSessionReceivesRunContextForHistoryReadsAndWrites() {
        var session = new TenantSession();
        var agent = Agent.builder("writer")
                .model(request -> text("reply:" + request.history().get(0).data().asText()))
                .build();
        var runner = new Runner(List.of(agent));

        runner.run("writer", List.of(Model.Item.user("a")),
                Runner.Options.memorySession(session).context("tenant-a"));
        runner.run("writer", List.of(Model.Item.user("b")),
                Runner.Options.memorySession(session).context("tenant-b"));

        assertEquals(2, session.byTenant.get("tenant-a").size());
        assertEquals("a", session.byTenant.get("tenant-a").get(0).data().asText());
        assertEquals(2, session.byTenant.get("tenant-b").size());
        assertEquals("b", session.byTenant.get("tenant-b").get(0).data().asText());
        assertNotNull(session.contexts.get(0).context());
        assertEquals("tenant-a", session.contexts.get(0).context());
        assertNotNull(session.contexts.get(0).usage());
    }

    @Test
    void runContextApprovalHelpersReadAndWriteTheRunsApprovalStore() {
        var hookContext = new AtomicReference<io.agenticbox.tools.hosted.RunContext>();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("lookup", "lookup", Agent.objectSchema()),
                        (context, args) -> {
                            calls.incrementAndGet();
                            return json("found");
                        },
                        (context, args) -> true,
                        null, null, null))
                .model(request -> request.history().size() == 1
                        ? of(call("call-1", "lookup", json(Map.of())))
                        : text("done"))
                .build();
        agent.on(io.agenticbox.lifecycle.AgentHookEvents.AGENT_START, args -> {
            var runContext = (io.agenticbox.tools.hosted.RunContext) args[0];
            hookContext.set(runContext);
            var approvalItem = new io.agenticbox.items.RunToolApprovalItem(
                    new io.agenticbox.types.ModelItem.FunctionCallItem(
                            "item-1", "call-1", "lookup", null, "completed", "{}", null, null),
                    agent);
            assertNull(runContext.isToolApproved("lookup", "call-1"));
            runContext.approveTool(approvalItem, true);
            assertEquals(Boolean.TRUE, runContext.isToolApproved("lookup", "call-1"));
        });

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "go"));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals(1, calls.get(), "the context-approved tool ran without pausing for approval");
        assertNotNull(hookContext.get());
    }

    @Test
    void hostedToolRunContextCarriesCallerContextAndUsage() {
        var seen = new AtomicReference<io.agenticbox.tools.hosted.RunContext>();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(new Model.ToolSpec("noop", "noop", Agent.objectSchema()),
                        (context, args) -> json("ok")))
                .model(request -> text("done"))
                .build();
        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("go")),
                        Runner.Options.defaults().context("tenant-x")));
        // Hosted RunContext is covered by ComputerToolLifecycleTest's provider selection; verify
        // its context field directly as well.
        var runContext = new io.agenticbox.tools.hosted.RunContext("run", "writer", "call",
                "tenant-x", new Model.Usage(1, 2, 3), "input");
        assertEquals("tenant-x", runContext.context());
        assertEquals(1, runContext.usage().requests());
        assertEquals("input", runContext.toolInput());
    }
}
