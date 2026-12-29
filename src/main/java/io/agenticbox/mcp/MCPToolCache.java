package io.agenticbox.mcp;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared discovery cache for MCP tool lists. Keys normally derive from the
 * server name; callable filters and custom generators can add agent or tenant
 * components. All keys generated for a server are retired together when that
 * server's tools are invalidated.
 */
public final class MCPToolCache {
    private static final Map<String, List<MCPTool>> DISCOVERY = new ConcurrentHashMap<>();
    private static final Map<String, Set<String>> KEYS_BY_SERVER = new ConcurrentHashMap<>();

    private MCPToolCache() {
    }

    public static List<MCPTool> get(String key) {
        return DISCOVERY.get(key);
    }

    public static void store(String key, List<MCPTool> tools) {
        storeForServer(key, key, tools);
    }

    public static void storeForServer(String serverName, String cacheKey, List<MCPTool> tools) {
        DISCOVERY.put(cacheKey, List.copyOf(tools));
        KEYS_BY_SERVER.computeIfAbsent(serverName, ignored -> ConcurrentHashMap.newKeySet())
                .add(cacheKey);
    }

    static void clearDiscovery(String serverName) {
        Set<String> keys = KEYS_BY_SERVER.remove(serverName);
        if (keys != null) {
            for (String key : keys) {
                DISCOVERY.remove(key);
            }
        }
        // Compatibility for entries written through the older store(key, tools) API.
        DISCOVERY.remove(serverName);
    }

    /** Drop every discovery entry associated with the given server name. */
    public static void invalidateServerToolsCache(String serverName) {
        clearDiscovery(serverName);
    }

    /** Remove all cached entries; primarily useful for isolated tests. */
    public static void clear() {
        DISCOVERY.clear();
        KEYS_BY_SERVER.clear();
    }

    static Set<String> keysForServer(String serverName) {
        Set<String> keys = KEYS_BY_SERVER.get(serverName);
        return keys == null ? Set.of() : Set.copyOf(keys);
    }
}
