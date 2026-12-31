package io.agenticbox.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Integration coverage for the streamable HTTP transport against a real local HTTP server:
 * initialization, tool discovery, tool invocation and reconnection after a close.
 */
@Tag("integration")
class MCPServerStreamableHttpIntegrationTest {

    private static MCPServerStreamableHttp server(String baseUrl) {
        return new MCPServerStreamableHttp(baseUrl, null, false, false,
                new MCPServerOptions().name("streamable-fixture"));
    }

    @Test
    void listsAndCallsToolsOverStreamableHttp() throws Exception {
        try (var fixture = new McpHttpFixture()) {
            var server = server(fixture.baseUrl());
            server.connect();
            try {
                assertTrue(server.isInitialized());
                assertEquals(List.of("echo"),
                        server.listTools().stream().map(MCPTool::name).toList());

                var result = server.callTool("echo", Map.of("text", "hi"), null);
                assertFalse(result.isError());
                assertEquals("echo:hi", result.content().get(0).path("text").asText());
            } finally {
                server.close();
            }
            assertTrue(fixture.methods().contains("initialize"));
            assertTrue(fixture.methods().contains("tools/list"));
            assertTrue(fixture.methods().contains("tools/call"));
        }
    }

    @Test
    void reconnectAfterCloseInitializesAFreshSession() throws Exception {
        try (var fixture = new McpHttpFixture()) {
            var server = server(fixture.baseUrl());
            server.connect();
            server.close();
            assertFalse(server.isInitialized());

            server.connect();
            try {
                assertTrue(server.isInitialized());
                assertEquals(1, server.listTools().size());
            } finally {
                server.close();
            }
            assertEquals(2, fixture.methods().stream().filter("initialize"::equals).count(),
                    "each connect performs its own initialization handshake");
        }
    }
}
