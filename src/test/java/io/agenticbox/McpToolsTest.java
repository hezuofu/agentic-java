package io.agenticbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.mcp.MCPServerOptions;
import io.agenticbox.mcp.MCPServers;
import io.agenticbox.mcp.MCPServerStdio;
import io.agenticbox.mcp.MCPToolCache;
import io.agenticbox.mcp.MCPToolFilter;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonMapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class McpToolsTest {
    @Test void discoversAllowlistedToolsAcrossPagesAndCallsApprovedToolOverStdio() {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var transport = new StdioClientTransport(ServerParameters.builder(java)
                .args("-cp", cp, Fixture.class.getName()).build(), McpJsonMapper.getDefault());
        try (var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(8)).build()) {
            client.initialize();
            var tools = McpTools.discover(client, Set.of("echo"), "local_", null, null, null);
            assertEquals(List.of("local_echo"), tools.stream().map(tool -> tool.spec().name()).toList());
            assertThrows(IllegalStateException.class, () -> McpTools.discover(client, Set.of("missing"), "", null, null, null));
            var agent = Agent.builder("editor").action(tools.get(0)).model(req -> {
                if (req.history().size() == 1) return Model.Response.of(Model.Response.call("echo-1", "local_echo",
                        Agent.json(Map.of("message", "a local note"))));
                return Model.Response.text(req.history().get(2).data().at("/text").asText());
            }).build();
            var runner = new Runner(List.of(agent));
            var waiting = assertInstanceOf(Runner.Paused.class, runner.run("editor", "echo the note"));
            var done = assertInstanceOf(Runner.Completed.class, runner.resume(waiting.checkpoint(), true));
            assertEquals("a local note", done.finalOutput().asText());
        }
    }

    @Test void discoversAndCallsToolOverServerWrapper() {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var options = new MCPServerOptions().name("fixture").requestTimeout(Duration.ofSeconds(8));
        var server = new MCPServerStdio(java, List.of("-cp", cp, Fixture.class.getName()), null, options);
        server.connect();
        try {
            var tools = McpTools.discover(server, Set.of("echo"), "local_", null, null, null);
            assertEquals(List.of("local_echo"), tools.stream().map(tool -> tool.spec().name()).toList());
            assertThrows(IllegalStateException.class,
                    () -> McpTools.discover(server, Set.of("missing"), "", null, null, null));
            var agent = Agent.builder("editor").action(tools.get(0)).model(req -> {
                if (req.history().size() == 1) return Model.Response.of(Model.Response.call("echo-1", "local_echo",
                        Agent.json(Map.of("message", "a local note"))));
                return Model.Response.text(req.history().get(2).data().at("/text").asText());
            }).build();
            var runner = new Runner(List.of(agent));
            var waiting = assertInstanceOf(Runner.Paused.class, runner.run("editor", "echo the note"));
            var done = assertInstanceOf(Runner.Completed.class, runner.resume(waiting.checkpoint(), true));
            assertEquals("a local note", done.finalOutput().asText());
        } finally {
            server.close();
        }
    }

    @Test void appliesStaticToolFilterAndPopulatesToolSpecComponents() {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var options = new MCPServerOptions().name("fixture").requestTimeout(Duration.ofSeconds(8));
        var server = new MCPServerStdio(java, List.of("-cp", cp, Fixture.class.getName()), null, options);
        server.connect();
        try {
            var blocked = MCPToolFilter.createMCPToolStaticFilter(null, List.of("echo"));
            var filtered = McpTools.discover(server, null, blocked, "", null, null, null);
            assertEquals(List.of("not_allowed"), filtered.stream().map(tool -> tool.spec().name()).toList());

            var allowed = McpTools.discover(server, Set.of("echo"), "local_", null, null, null);
            assertEquals(List.of("local_echo"), allowed.stream().map(tool -> tool.spec().name()).toList());
            var spec = allowed.get(0).spec();
            assertEquals("Echo a note", spec.description());
            assertEquals(false, spec.strict());
            assertEquals("echo", spec.providerData().path("name").asText());
            assertNull(spec.mcpAnnotations());
            assertEquals(List.of(), spec.allowedCallers());
            assertEquals(false, spec.deferLoading());
        } finally {
            server.close();
        }
    }

    @Test void cachesAndInvalidatesServerToolList() {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var options = new MCPServerOptions().name("fixture").cacheToolsList(true).requestTimeout(Duration.ofSeconds(8));
        var server = new MCPServerStdio(java, List.of("-cp", cp, Fixture.class.getName()), null, options);
        server.connect();
        try {
            var first = McpTools.discover(server, Set.of("echo"), "local_", null, null, null);
            var second = McpTools.discover(server, Set.of("echo"), "local_", null, null, null);
            assertEquals(List.of("local_echo"), first.stream().map(tool -> tool.spec().name()).toList());
            assertEquals(List.of("local_echo"), second.stream().map(tool -> tool.spec().name()).toList());
            MCPToolCache.invalidateServerToolsCache(server.name());
            server.invalidateToolsCache();
            var third = McpTools.discover(server, Set.of("echo"), "local_", null, null, null);
            assertEquals(List.of("local_echo"), third.stream().map(tool -> tool.spec().name()).toList());
        } finally {
            server.close();
        }
    }

    @Test void readsResourcesAndPromptsOverServerWrapper() {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var options = new MCPServerOptions().name("fixture").requestTimeout(Duration.ofSeconds(8));
        var server = new MCPServerStdio(java, List.of("-cp", cp, Fixture.class.getName()), null, options);
        server.connect();
        try {
            var resources = server.listResources();
            assertEquals(1, resources.size());
            assertEquals("note://books", resources.get(0).uri());
            var templates = server.listResourceTemplates();
            assertEquals("note://{id}", templates.get(0).uriTemplate());
            var contents = server.readResource("note://books");
            assertEquals(1, contents.size());
            assertInstanceOf(io.agenticbox.mcp.TextResourceContent.class, contents.get(0));
            assertEquals("a note", ((io.agenticbox.mcp.TextResourceContent) contents.get(0)).text());

            var prompts = server.listPrompts();
            assertEquals(1, prompts.size());
            assertEquals("summarize", prompts.get(0).name());
            var result = server.getPrompt("summarize", Map.of());
            assertEquals(1, result.messages().size());
            assertEquals("Summarize the note.", result.messages().get(0).content().path("text").asText());
        } finally {
            server.close();
        }
    }

    @Test void managesServerLifecycleAndReconnect() {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var options = new MCPServerOptions().requestTimeout(Duration.ofSeconds(8));
        var good = new MCPServerStdio(java, List.of("-cp", cp, Fixture.class.getName()), null, options);
        var bad = new MCPServerStdio("definitely-not-a-real-command", List.of(), null, options);
        var servers = MCPServers.open(List.of(good, bad),
                new MCPServers.Options().connectTimeoutMs(3_000L));
        try {
            assertEquals(1, servers.active().size());
            assertEquals(good, servers.active().get(0));
            assertEquals(1, servers.failed().size());
            assertEquals(bad, servers.failed().get(0));

            servers.reconnect(true);
            assertEquals(1, servers.active().size());
            assertEquals(good, servers.active().get(0));
            assertEquals(1, servers.failed().size());
            assertEquals(bad, servers.failed().get(0));
        } finally {
            servers.close();
        }
    }

    @Test void detectsDuplicateToolNamesAcrossServers() {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var options = new MCPServerOptions().requestTimeout(Duration.ofSeconds(8));
        var server1 = new MCPServerStdio(java, List.of("-cp", cp, Fixture.class.getName()), null, options);
        var server2 = new MCPServerStdio(java, List.of("-cp", cp, Fixture.class.getName()), null, options);
        server1.connect();
        server2.connect();
        try {
            assertThrows(io.agenticbox.error.UserError.class,
                    () -> McpTools.discoverAll(List.of(server1, server2), null, "", null, null, null));
        } finally {
            server1.close();
            server2.close();
        }
    }

    public static class Fixture {
        public static void main(String[] args) throws Exception {
            var json = new ObjectMapper();
            var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            var out = new PrintWriter(System.out, true, StandardCharsets.UTF_8);
            String line;
            while ((line = in.readLine()) != null) {
                var request = json.readTree(line);
                if (!request.has("id")) continue;
                var params = request.path("params");
                var response = json.createObjectNode().put("jsonrpc", "2.0");
                response.set("id", request.get("id"));
                Object result = switch (request.path("method").asText()) {
                    case "initialize" -> Map.of("protocolVersion", params.path("protocolVersion").asText(),
                            "capabilities", Map.of("tools", Map.of(), "resources", Map.of(), "prompts", Map.of()),
                            "serverInfo", Map.of("name", "fixture", "version", "1"));
                    case "tools/list" -> params.hasNonNull("cursor") ? Map.of("tools", List.of(Map.of("name", "echo",
                            "description", "Echo a note", "inputSchema", Map.of("type", "object",
                                    "properties", Map.of("message", Map.of("type", "string")), "required", List.of("message")))))
                            : Map.of("tools", List.of(Map.of("name", "not_allowed", "inputSchema", Map.of("type", "object"))),
                                    "nextCursor", "next");
                    case "tools/call" -> Map.of("isError", !params.path("name").asText().equals("echo"),
                            "content", List.of(Map.of("type", "text", "text", params.at("/arguments/message").asText())));
                    case "resources/list" -> Map.of("resources", List.of(Map.of(
                            "uri", "note://books", "name", "Books", "mimeType", "text/plain")));
                    case "resources/templates/list" -> Map.of("resourceTemplates", List.of(Map.of(
                            "uriTemplate", "note://{id}", "name", "Note template")));
                    case "resources/read" -> Map.of("contents", List.of(Map.of(
                            "uri", params.at("/uri").asText(), "mimeType", "text/plain", "text", "a note")));
                    case "prompts/list" -> Map.of("prompts", List.of(Map.of(
                            "name", "summarize", "description", "Summarize a note")));
                    case "prompts/get" -> Map.of("description", "Summarize a note",
                            "messages", List.of(Map.of("role", "user",
                                    "content", Map.of("type", "text", "text", "Summarize the note."))));
                    default -> throw new IllegalStateException("Unexpected test message");
                };
                response.set("result", json.valueToTree(result));
                out.println(json.writeValueAsString(response));
            }
        }
    }
}
