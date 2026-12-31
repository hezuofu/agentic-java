package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.mcp.CallToolResult;
import io.agenticbox.mcp.MCPTool;
import io.agenticbox.mcp.MCPToolCache;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Tracing;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pins the MCP annotation on a tool's function span: {@code mcp.ts} writes
 * {@code spanData['mcp_data'] = { server }} while the call runs, using the redacted external
 * server name. The span stays silent for plain function tools.
 */
class McpFunctionSpanTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private final RunnerSpansTest.Recorder recorder = new RunnerSpansTest.Recorder();

    @BeforeEach
    void installRecorder() {
        MCPToolCache.clear();
        Tracing.setTracingDisabled(false);
        Tracing.setTraceProcessors(List.of(recorder));
    }

    @AfterEach
    void restoreProcessors() {
        Tracing.setTraceProcessors(List.of(Tracing.defaultProcessor()));
        MCPToolCache.clear();
    }

    @Test
    void theToolSpanNamesTheServerWithItsRedactedExternalName() {
        // Credentials, query and fragment must never reach the span.
        var server = server("https://alice:s3cret@mcp.example.com/tools?token=abc", false);
        var agent = Agent.builder("bob")
                .mcpServer(server)
                .model(new Model() {
                    int calls = 0;

                    @Override public Model.Response respond(Model.Request request) {
                        if (calls++ == 0) {
                            return new Model.Response(List.of(Model.Response.call("call-1", "weather",
                                    Agent.json(Map.of("city", "SF")))), new Model.Usage(1, 0, 0));
                        }
                        return Model.Response.text("done");
                    }
                })
                .build();

        assertInstanceOf(Runner.Completed.class, new Runner(List.of(agent)).run("bob", "weather?"));

        JsonNode function = functionSpan("weather");
        assertEquals("https://mcp.example.com/tools",
                function.path("span_data").path("mcp_data").path("server").asText(),
                "the span records the redacted server, not the raw endpoint");
    }

    @Test
    void aPlainFunctionToolLeavesTheMcpFieldEmpty() {
        var tool = new Agent.Tool(new Model.ToolSpec("measure", "measure", Agent.objectSchema()),
                (ctx, args) -> Agent.json(1));
        var agent = Agent.builder("bob").action(tool).model(new Model() {
            int calls = 0;

            @Override public Model.Response respond(Model.Request request) {
                if (calls++ == 0) {
                    return new Model.Response(List.of(Model.Response.call("call-1", "measure",
                            Agent.json(Map.of()))), new Model.Usage(1, 0, 0));
                }
                return Model.Response.text("done");
            }
        }).build();

        assertInstanceOf(Runner.Completed.class, new Runner(List.of(agent)).run("bob", "measure"));

        assertTrue(functionSpan("measure").path("span_data").path("mcp_data").isMissingNode(),
                "a tool with no MCP origin carries no mcp_data");
    }

    /** The ended function span named {@code toolName}; exactly one must exist. */
    private JsonNode functionSpan(String toolName) {
        Optional<Span<?>> match = recorder.ended.stream()
                .filter(span -> span.spanData() instanceof SpanData.FunctionSpanData)
                .filter(span -> toolName.equals(((SpanData.FunctionSpanData) span.spanData()).name()))
                .findFirst();
        assertTrue(match.isPresent(), "one function span named " + toolName);
        return match.get().toJson();
    }

    private static io.agenticbox.mcp.MCPServer server(String name, boolean cacheToolsList) {
        var schema = JSON.objectNode().put("type", "object");
        var tools = List.of(new MCPTool("weather", null, "weather", schema, JSON.nullNode(), null));
        // MCPServer is a wide interface; a proxy answers only what discovery and invocation reach.
        return (io.agenticbox.mcp.MCPServer) Proxy.newProxyInstance(
                io.agenticbox.mcp.MCPServer.class.getClassLoader(),
                new Class<?>[]{io.agenticbox.mcp.MCPServer.class},
                (self, method, args) -> switch (method.getName()) {
                    case "name" -> name;
                    case "isInitialized" -> true;
                    case "cacheToolsList" -> cacheToolsList;
                    case "useStructuredContent" -> false;
                    case "toolFilter" -> null;
                    case "toolMetaResolver" -> null;
                    case "toolInputGuardrails", "toolOutputGuardrails" -> List.of();
                    case "errorFunction" -> null;
                    case "hasErrorFunction" -> false;
                    case "listTools" -> tools;
                    case "callTool" -> new CallToolResult(JSON.arrayNode(), false, JSON.nullNode(), Map.of());
                    case "toString" -> "FakeMCPServer[" + name + "]";
                    case "hashCode" -> System.identityHashCode(self);
                    case "equals" -> self == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

}
