package io.agenticbox;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.mcp.CallToolResult;
import io.agenticbox.mcp.MCPServer;
import io.agenticbox.mcp.MCPTool;
import io.agenticbox.mcp.MCPToolFilter;
import io.agenticbox.mcp.MCPToolNames;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class McpDiscoveryOptionsTest {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    @BeforeEach
    void clearDiscoveryCache() {
        io.agenticbox.mcp.MCPToolCache.clear();
    }

    @Test
    void callableFilterReceivesContextAndCanSelectTools() {
        var seen = new ArrayList<String>();
        var agent = Agent.builder("writer").model(request -> Model.Response.text("done")).build();
        var runContext = new Agent.Context("run-1", "writer", null, new Cancellation());
        var filter = MCPToolFilter.callable((context, tool) -> {
            assertEquals(runContext, context.runContext());
            assertEquals(agent, context.agent());
            assertEquals("fixture", context.serverName());
            seen.add(tool.name());
            return tool.name().equals("keep");
        });
        var server = server("fixture", List.of(tool("keep"), tool("blocked")), filter, null);

        var tools = McpTools.discoverAll(List.of(server), null, null, "", null, null, null,
                new McpTools.DiscoveryOptions(runContext, agent));

        assertEquals(List.of("keep", "blocked"), seen);
        assertEquals(List.of("keep"), tools.stream().map(action -> action.spec().name()).toList());
    }

    @Test
    void callableFilterRetainsToolsWithoutCompleteContext() {
        var filter = MCPToolFilter.callable((context, tool) -> false);
        var server = server("fixture", List.of(tool("echo")), filter, null);

        var tools = McpTools.discoverAll(List.of(server), null, null, "", null, null, null);

        assertEquals(List.of("echo"), tools.stream().map(action -> action.spec().name()).toList());
    }

    @Test
    void prefixedDiscoveryUsesPublicNameButInvokesOriginalToolName() throws Exception {
        var invoked = new AtomicReference<String>();
        var server = server("fixture", List.of(tool("echo")), null, invoked);

        var tools = McpTools.discoverAll(List.of(server), null, null, "", null, null, null,
                new McpTools.DiscoveryOptions(null, null, true, Set.of()));

        var tool = assertInstanceOf(Agent.Tool.class, tools.get(0));
        assertEquals("mcp_fixture__echo", tool.spec().name());
        tool.handler().run(new Agent.Context("run", "writer", "call", new Cancellation()),
                JSON.objectNode());
        assertEquals("echo", invoked.get());
    }

    @Test
    void duplicatePrefixedBaseNamesReceiveDistinctStableHashes() {
        var key0 = new MCPToolNames.ToolKey(0, 0);
        var key1 = new MCPToolNames.ToolKey(1, 0);
        var batches = List.of(
                new MCPToolNames.ToolBatch("same", 0, List.of("echo")),
                new MCPToolNames.ToolBatch("same", 1, List.of("echo")));

        var names = MCPToolNames.assignPrefixedNames(batches, Set.of());

        String first = names.get(key0);
        String second = names.get(key1);
        assertNotEquals(first, second);
        assertTrue(first.startsWith("mcp_same__echo_"));
        assertTrue(second.startsWith("mcp_same__echo_"));
        assertEquals("mcp_same__echo_" + sha1("same\0echo").substring(0, 8), first);
        assertEquals("mcp_same__echo_" + sha1("same\0echo\0" + 1).substring(0, 8), second);
    }

    @Test
    void reservedAndLongNamesAreShortenedTo64Characters() {
        String longTool = "x".repeat(80);
        var key = new MCPToolNames.ToolKey(0, 0);
        var longNames = MCPToolNames.assignPrefixedNames(
                List.of(new MCPToolNames.ToolBatch("server", 0, List.of(longTool))), Set.of());
        String longName = longNames.get(key);
        assertEquals(64, longName.length());
        assertTrue(longName.endsWith("_" + sha1("server\0" + longTool).substring(0, 8)));

        var reservedNames = MCPToolNames.assignPrefixedNames(
                List.of(new MCPToolNames.ToolBatch("server", 0, List.of("echo"))),
                Set.of("mcp_server__echo"));
        String reserved = reservedNames.get(key);
        assertNotEquals("mcp_server__echo", reserved);
        assertTrue(reserved.length() <= 64);
        assertTrue(reserved.endsWith("_" + sha1("server\0echo").substring(0, 8)));
    }

    @Test
    void serverNameRedactionRemovesCredentialsQueryAndFragment() {
        assertEquals("sse: https://example.com:8443/mcp",
                MCPToolNames.externalServerName(
                        "sse: https://user:secret@example.com:8443/mcp?token=secret#fragment"));
        assertEquals("streamable-http: <redacted endpoint>",
                MCPToolNames.externalServerName("streamable-http: not a url"));
        assertEquals("fixture", MCPToolNames.externalServerName("fixture"));
    }

    @Test
    void callableFilterDefaultCacheKeyIncludesAgentAndInvalidationClearsIt() {
        var firstAgent = Agent.builder("writer").model(request -> Model.Response.text("done")).build();
        var secondAgent = Agent.builder("editor").model(request -> Model.Response.text("done")).build();
        var context = new Agent.Context("run-1", "writer", null, new Cancellation());
        var listings = new AtomicInteger();
        var filter = MCPToolFilter.callable((ignored, tool) -> true);
        var server = server("fixture", List.of(tool("echo")), filter, null, true, listings);
        var first = new McpTools.DiscoveryOptions(context, firstAgent);
        var second = new McpTools.DiscoveryOptions(context, secondAgent);

        McpTools.discover(server, null, filter, "", null, null, null, first);
        McpTools.discover(server, null, filter, "", null, null, null, first);
        assertEquals(1, listings.get());
        McpTools.discover(server, null, filter, "", null, null, null, second);
        assertEquals(2, listings.get());

        io.agenticbox.mcp.MCPToolCache.invalidateServerToolsCache("fixture");
        McpTools.discover(server, null, filter, "", null, null, null, first);
        assertEquals(3, listings.get());
    }

    @Test
    void customCacheKeyReceivesContextAndControlsSharedListing() throws Exception {
        var agent = Agent.builder("writer").model(request -> Model.Response.text("done")).build();
        var context = new Agent.Context("run-1", "writer", null, new Cancellation());
        var listings = new AtomicInteger();
        var seenKeys = new ArrayList<String>();
        var server = server("fixture", List.of(tool("echo")), null, null, true, listings);
        var generator = (io.agenticbox.mcp.MCPToolCacheKeyGenerator) keyContext -> {
            assertEquals(context, keyContext.runContext());
            assertEquals(agent, keyContext.agent());
            assertEquals(server, keyContext.server());
            String key = "tenant-a";
            seenKeys.add(key);
            return key;
        };
        var options = new McpTools.DiscoveryOptions(context, agent, false, Set.of(), generator);

        McpTools.discover(server, null, null, "", null, null, null, options);
        McpTools.discover(server, null, null, "", null, null, null, options);

        assertEquals(List.of("tenant-a", "tenant-a"), seenKeys);
        assertEquals(1, listings.get());
    }

    private static MCPTool tool(String name) {
        var schema = JSON.objectNode().put("type", "object");
        return new MCPTool(name, null, name, schema, JSON.nullNode(), null);
    }

    private static MCPServer server(String name, List<MCPTool> tools, MCPToolFilter filter,
                                    AtomicReference<String> invoked) {
        return server(name, tools, filter, invoked, false, null);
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
                    case "toolMetaResolver", "errorFunction" -> null;
                    case "hasErrorFunction" -> false;
                    case "toolInputGuardrails", "toolOutputGuardrails" -> java.util.List.of();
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

    private static String sha1(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }
}
