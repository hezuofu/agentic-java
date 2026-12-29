package io.agenticbox;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.error.UserError;
import io.agenticbox.mcp.CallToolResult;
import io.agenticbox.mcp.MCPServer;
import io.agenticbox.mcp.MCPTool;
import io.agenticbox.mcp.MCPToolCache;
import io.agenticbox.mcp.MCPToolFilter;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Verifies the runner's automatic per-agent MCP discovery: static actions and
 * freshly discovered MCP tools are combined per model step, callable filters see
 * the live context/agent, duplicate names fail closed, and repeated discovery is
 * served from the shared cache without redundant list calls.
 */
class AgentMcpIntegrationTest {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    @BeforeEach
    void clearDiscoveryCache() {
        MCPToolCache.clear();
    }

    @Test
    void mcpToolIsExposedToModelAndInvocationReachesRawServer() throws Exception {
        var invoked = new AtomicReference<String>();
        var seenTools = new ArrayList<String>();
        var server = server("fixture", List.of(tool("weather")), null, invoked, true, null);
        var agent = Agent.builder("bob")
                .mcpServer(server)
                .model(new Model() {
                    int calls = 0;

                    @Override
                    public Model.Response respond(Model.Request request) {
                        request.tools().forEach(spec -> seenTools.add(spec.name()));
                        if (calls++ == 0) {
                            return new Model.Response(List.of(Model.Response.call("call-1", "weather",
                                    Agent.json(Map.of("city", "SF")))), new Model.Usage(1, 0, 0));
                        }
                        return Model.Response.text("done");
                    }
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("bob", "weather?"));

        assertEquals("done", completed.finalOutput().asText());
        assertTrue(seenTools.contains("weather"), "MCP tool should be exposed to the model");
        assertEquals("weather", invoked.get());
    }

    @Test
    void callableFilterReceivesCurrentContextAndAgent() {
        var seenContext = new AtomicReference<Agent.Context>();
        var seenAgent = new AtomicReference<Agent>();
        var filter = MCPToolFilter.callable((context, tool) -> {
            seenContext.set(context.runContext());
            seenAgent.set(context.agent());
            return tool.name().equals("weather");
        });
        var server = server("filtered", List.of(tool("weather"), tool("secret")), filter, null, true, null);
        var agent = Agent.builder("bob")
                .mcpServer(server)
                .model(request -> Model.Response.text("done"))
                .build();

        assertInstanceOf(Runner.Completed.class, new Runner(List.of(agent)).run("bob", "start"));

        assertSame(agent, seenAgent.get());
        assertNotNull(seenContext.get());
        assertEquals("bob", seenContext.get().agent());
        assertNotNull(seenContext.get().runId());
    }

    @Test
    void staticActionsRemainAvailableAlongsideMcpTools() throws Exception {
        var invokedMcp = new AtomicReference<String>();
        var staticRun = new AtomicReference<JsonNode>();
        var seenTools = new ArrayList<String>();
        var server = server("fixture", List.of(tool("weather")), null, invokedMcp, true, null);
        var agent = Agent.builder("bob")
                .mcpServer(server)
                .action(new Agent.Tool(new Model.ToolSpec("static_tool", "static", Agent.objectSchema()),
                        (context, arguments) -> {
                            staticRun.set(arguments);
                            return Agent.json(Map.of("ok", true));
                        }, null, null, null, null, null))
                .model(new Model() {
                    int calls = 0;

                    @Override
                    public Model.Response respond(Model.Request request) {
                        if (calls++ == 0) {
                            request.tools().forEach(spec -> seenTools.add(spec.name()));
                            return new Model.Response(List.of(Model.Response.call("call-1", "static_tool",
                                    Agent.json(Map.of("x", 1)))), new Model.Usage(1, 0, 0));
                        }
                        return Model.Response.text("done");
                    }
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("bob", "start"));

        assertTrue(seenTools.contains("static_tool"));
        assertTrue(seenTools.contains("weather"));
        assertNotNull(staticRun.get());
        assertNull(invokedMcp.get());
    }

    @Test
    void duplicateNameConflictFailsClearly() {
        var server = server("fixture", List.of(tool("shared")), null, null, true, null);
        var agent = Agent.builder("bob")
                .mcpServer(server)
                .action(new Agent.Tool(new Model.ToolSpec("shared", "static shared", Agent.objectSchema()),
                        (context, arguments) -> Agent.json("static"), null, null, null, null, null))
                .model(request -> Model.Response.text("done"))
                .build();

        var failure = assertThrows(UserError.class, () -> new Runner(List.of(agent)).run("bob", "start"));
        assertTrue(failure.getMessage().contains("shared"));
    }

    @Test
    void serverQualifiedNamingExposesPrefixedToolAndStillInvokesRawServer() throws Exception {
        var invoked = new AtomicReference<String>();
        var server = server("fixture", List.of(tool("weather")), null, invoked, true, null);
        var agent = Agent.builder("bob")
                .mcpServer(server)
                .mcpConfig(Agent.McpConfig.builder().includeServerInToolNames(true).build())
                .model(new Model() {
                    int calls = 0;

                    @Override
                    public Model.Response respond(Model.Request request) {
                        if (calls++ == 0) {
                            return new Model.Response(List.of(Model.Response.call("call-1", "mcp_fixture__weather",
                                    Agent.json(Map.of("city", "SF")))), new Model.Usage(1, 0, 0));
                        }
                        return Model.Response.text("done");
                    }
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("bob", "weather"));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals("weather", invoked.get());
    }

    @Test
    void configuredApprovalPolicyPausesMcpToolThenExecutesOnApproval() throws Exception {
        var invoked = new AtomicReference<String>();
        var server = server("fixture", List.of(tool("weather")), null, invoked, true, null);
        var agent = Agent.builder("bob")
                .mcpServer(server)
                .mcpConfig(Agent.McpConfig.builder()
                        .toolNeedsApproval((context, arguments) -> true)
                        .build())
                .model(new Model() {
                    int calls = 0;

                    @Override
                    public Model.Response respond(Model.Request request) {
                        if (calls++ == 0) {
                            return new Model.Response(List.of(Model.Response.call("call-1", "weather",
                                    Agent.json(Map.of("city", "SF")))), new Model.Usage(1, 0, 0));
                        }
                        return Model.Response.text("done");
                    }
                })
                .build();
        var runner = new Runner(List.of(agent));

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("bob", "weather?"));
        assertNull(invoked.get(), "tool must not run before approval");
        var completed = assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), true));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals("weather", invoked.get());
    }

    @Test
    void repeatedDiscoveryServesFromSharedCacheWithoutRelisting() throws Exception {
        var listings = new AtomicInteger();
        var server = server("fixture", List.of(tool("weather")), null, null, true, listings);
        var agent = Agent.builder("bob")
                .mcpServer(server)
                .model(new Model() {
                    int calls = 0;

                    @Override
                    public Model.Response respond(Model.Request request) {
                        if (calls == 0) {
                            calls++;
                            return new Model.Response(List.of(Model.Response.call("call-1", "weather",
                                    Agent.json(Map.of("city", "SF")))), new Model.Usage(1, 0, 0));
                        }
                        if (calls == 1) {
                            calls++;
                            return new Model.Response(List.of(Model.Response.call("call-2", "weather",
                                    Agent.json(Map.of("city", "NY")))), new Model.Usage(1, 0, 0));
                        }
                        return Model.Response.text("done");
                    }
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("bob", "weather twice"));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals(1, listings.get());
    }

    private static MCPTool tool(String name) {
        var schema = JSON.objectNode().put("type", "object");
        return new MCPTool(name, null, name, schema, JSON.nullNode(), null);
    }

    private static MCPServer server(String name, List<MCPTool> tools, MCPToolFilter filter,
                                    AtomicReference<String> invoked, boolean cacheToolsList,
                                    AtomicInteger listings) {
        return (MCPServer) Proxy.newProxyInstance(MCPServer.class.getClassLoader(),
                new Class<?>[]{MCPServer.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "name" -> name;
                    case "isInitialized" -> true;
                    case "cacheToolsList" -> cacheToolsList;
                    case "useStructuredContent" -> false;
                    case "toolFilter" -> filter;
                    case "toolMetaResolver" -> null;
                    case "toolInputGuardrails" -> List.of();
                    case "toolOutputGuardrails" -> List.of();
                    case "errorFunction" -> null;
                    case "hasErrorFunction" -> false;
                    case "listTools" -> {
                        if (listings != null) listings.incrementAndGet();
                        yield tools;
                    }
                    case "callTool" -> {
                        if (invoked != null) invoked.set((String) args[0]);
                        yield new CallToolResult(JSON.arrayNode(), false, JSON.nullNode(), Map.of());
                    }
                    case "toString" -> "FakeMCPServer[" + name + "]";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
