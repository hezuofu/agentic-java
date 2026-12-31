package io.agenticbox.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Pins the discovery cache: entries are retired per server name when invalidated, the cached tool
 * list of a server is dropped by close/connect, and an uncached server re-lists on every call.
 */
class MCPToolCacheInvalidationTest {

    @AfterEach
    void resetCache() {
        MCPToolCache.clear();
    }

    private static MCPTool tool(String name) {
        return new MCPTool(name, null, "", AgentJson.object(), null, null);
    }

    /** Small helper so the test does not need a schema constant. */
    private static final class AgentJson {
        static com.fasterxml.jackson.databind.JsonNode object() {
            return new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
                    .put("type", "object");
        }
    }

    @Test
    void invalidationRetiresEveryKeyStoredForOneServerOnly() {
        MCPToolCache.storeForServer("alpha", "alpha", List.of(tool("a")));
        MCPToolCache.storeForServer("alpha", "alpha:tenant-1", List.of(tool("a")));
        MCPToolCache.storeForServer("beta", "beta", List.of(tool("b")));

        assertNotNull(MCPToolCache.get("alpha:tenant-1"));
        assertTrue(MCPToolCache.keysForServer("alpha").containsAll(
                List.of("alpha", "alpha:tenant-1")));

        MCPToolCache.invalidateServerToolsCache("alpha");

        assertNull(MCPToolCache.get("alpha"));
        assertNull(MCPToolCache.get("alpha:tenant-1"));
        assertEquals(tool("b"), MCPToolCache.get("beta").get(0),
                "another server's cached tools survive the invalidation");
        assertTrue(MCPToolCache.keysForServer("alpha").isEmpty());
    }

    @Test
    void clearRemovesEveryServerEntry() {
        MCPToolCache.storeForServer("alpha", "alpha", List.of(tool("a")));
        MCPToolCache.storeForServer("beta", "beta", List.of(tool("b")));

        MCPToolCache.clear();

        assertNull(MCPToolCache.get("alpha"));
        assertNull(MCPToolCache.get("beta"));
        assertTrue(MCPToolCache.keysForServer("alpha").isEmpty());
    }

    @Test
    void cachedServerListsOnceAndCloseReinvalidates() throws Exception {
        try (var fixture = new McpHttpFixture()) {
            var server = new MCPServerSSE(fixture.baseUrl(),
                    new MCPServerOptions().name("cache-fixture").cacheToolsList(true));
            server.connect();
            try {
                server.listTools();
                server.listTools();
                assertEquals(1, fixture.methods().stream().filter("tools/list"::equals).count(),
                        "the second listing is served from the local cache");
            } finally {
                server.close();
            }

            server.connect();
            try {
                server.listTools();
                assertEquals(2, fixture.methods().stream().filter("tools/list"::equals).count(),
                        "reconnecting invalidated the cached list");
            } finally {
                server.close();
            }
        }
    }

    @Test
    void uncachedServerRelistsOnEveryCall() throws Exception {
        try (var fixture = new McpHttpFixture()) {
            var server = new MCPServerSSE(fixture.baseUrl(),
                    new MCPServerOptions().name("no-cache-fixture").cacheToolsList(false));
            server.connect();
            try {
                server.listTools();
                server.listTools();
                assertEquals(2, fixture.methods().stream().filter("tools/list"::equals).count());
            } finally {
                server.close();
            }
        }
    }
}
