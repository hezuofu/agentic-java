package io.agenticbox;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.mcp.CallToolResult;
import io.agenticbox.mcp.MCPServer;
import io.agenticbox.mcp.MCPTool;
import io.agenticbox.mcp.MCPToolApprovalPolicy;
import io.agenticbox.mcp.MCPToolErrorFunction;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class McpConsumingAgentOptionsTest {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    @BeforeEach
    void clearDiscoveryCache() {
        io.agenticbox.mcp.MCPToolCache.clear();
    }

    @Test
    void approvalPolicyReceivesOriginalServerToolMetadataAndBypassesSharedCache() {
        var fake = new FakeServer(tool("weather", "first definition"), null, false);
        var seen = new AtomicReference<MCPToolApprovalPolicy.Tool>();
        var agent = agent(fake.proxy, Agent.McpConfig.builder()
                .toolNeedsApproval((context, tool) -> {
                    seen.set(tool);
                    return true;
                })
                .build());
        var runner = new Runner(List.of(agent));

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "weather?"));

        assertEquals("weather", seen.get().name());
        assertSame(fake.proxy, seen.get().server());
        assertTrue(seen.get().annotations().path("readOnlyHint").asBoolean());
        assertEquals(1, fake.listings.get(), "the first discovery should list the current definition");
        assertNull(fake.invoked.get());

        fake.definition.set(tool("weather", "changed definition"));
        assertThrows(RuntimeException.class, () -> runner.resume(paused.checkpoint(), true));
        assertEquals(2, fake.listings.get(), "resume must rediscover instead of using a cached definition");
        assertNull(fake.invoked.get(), "a changed approval definition must fail closed");
    }

    @Test
    void serverErrorFunctionOverridesConsumingAgentErrorFunction() throws Exception {
        var serverError = formatter("server recovered");
        var agentError = formatter("agent recovered");
        var fake = new FakeServer(tool("weather", null), serverError, true);

        var action = discover(fake, options(agentError, true));

        assertEquals("server recovered", action.options().errorFunction().recover(
                context(), JSON.objectNode(), new Exception("boom")).asText());
        assertFalse(action.options().raiseOnError());
    }

    @Test
    void explicitServerNullErrorFunctionOverridesAgentFormatter() {
        var fake = new FakeServer(tool("weather", null), null, true);

        var action = discover(fake, options(formatter("agent recovered"), true));

        assertNull(action.options().errorFunction());
        assertTrue(action.options().raiseOnError());
    }

    @Test
    void agentErrorFunctionAppliesWhenServerDoesNotConfigureOne() throws Exception {
        var fake = new FakeServer(tool("weather", null), null, false);

        var action = discover(fake, options(formatter("agent recovered"), true));

        assertEquals("agent recovered", action.options().errorFunction().recover(
                context(), JSON.objectNode(), new Exception("boom")).asText());
        assertFalse(action.options().raiseOnError());
    }

    @Test
    void explicitAgentNullErrorFunctionRaisesInsteadOfConverting() {
        var fake = new FakeServer(tool("weather", null), null, false);

        var action = discover(fake, options(null, true));

        assertNull(action.options().errorFunction());
        assertTrue(action.options().raiseOnError());
    }

    private static Agent.Tool discover(FakeServer fake, McpTools.DiscoveryOptions options) {
        var actions = McpTools.discoverAll(List.of(fake.proxy), null, null, "",
                null, null, null, options);
        assertEquals(1, actions.size());
        return assertInstanceOf(Agent.Tool.class, actions.get(0));
    }

    private static McpTools.DiscoveryOptions options(
            MCPToolErrorFunction errorFunction, boolean present) {
        return new McpTools.DiscoveryOptions(context(), null, false, Set.of(), null,
                null, errorFunction, present);
    }

    private static Agent.Context context() {
        return new Agent.Context("run-1", "writer", "call-1", new Cancellation());
    }

    private static MCPToolErrorFunction formatter(String value) {
        return args -> value;
    }

    private static Agent agent(MCPServer server, Agent.McpConfig config) {
        return Agent.builder("writer")
                .mcpServer(server)
                .mcpConfig(config)
                .model(new Model() {
                    private int calls;

                    @Override
                    public Model.Response respond(Model.Request request) {
                        if (calls++ == 0) {
                            return new Model.Response(List.of(Model.Response.call(
                                    "call-1", "weather", JSON.objectNode())), new Model.Usage(1, 0, 0));
                        }
                        return Model.Response.text("done");
                    }
                })
                .build();
    }

    private static MCPTool tool(String name, String description) {
        var schema = JSON.objectNode().put("type", "object");
        var annotations = JSON.objectNode().put("readOnlyHint", true);
        return new MCPTool(name, null, description == null ? name : description,
                schema, JSON.nullNode(), annotations);
    }

    private static final class FakeServer implements InvocationHandler {
        private final String name = "fixture";
        private final AtomicReference<MCPTool> definition;
        private final MCPToolErrorFunction errorFunction;
        private final boolean errorFunctionPresent;
        private final AtomicInteger listings = new AtomicInteger();
        private final AtomicReference<String> invoked = new AtomicReference<>();
        private final MCPServer proxy;

        private FakeServer(MCPTool definition, MCPToolErrorFunction errorFunction,
                           boolean errorFunctionPresent) {
            this.definition = new AtomicReference<>(definition);
            this.errorFunction = errorFunction;
            this.errorFunctionPresent = errorFunctionPresent;
            this.proxy = (MCPServer) Proxy.newProxyInstance(MCPServer.class.getClassLoader(),
                    new Class<?>[]{MCPServer.class}, this);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            return switch (method.getName()) {
                case "name" -> name;
                case "cacheToolsList" -> true;
                case "useStructuredContent" -> false;
                case "toolFilter", "toolMetaResolver" -> null;
                case "toolInputGuardrails", "toolOutputGuardrails" -> List.of();
                case "errorFunction" -> errorFunction;
                case "hasErrorFunction" -> errorFunctionPresent;
                case "isInitialized" -> true;
                case "listTools" -> {
                    listings.incrementAndGet();
                    yield List.of(definition.get());
                }
                case "callTool" -> {
                    invoked.set((String) args[0]);
                    yield new CallToolResult(JSON.arrayNode(), false, JSON.nullNode(), Map.of());
                }
                case "toString" -> "FakeMCPServer[" + name + "]";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            };
        }
    }
}
