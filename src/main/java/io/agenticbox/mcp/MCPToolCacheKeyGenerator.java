package io.agenticbox.mcp;

/**
 * Generates a discovery-cache key. Custom keys may incorporate the run
 * context, agent, server, or application tenant/session boundaries.
 */
@FunctionalInterface
public interface MCPToolCacheKeyGenerator {
    String generate(MCPToolCacheKeyContext context) throws Exception;

    /** TypeScript-compatible default: server name, or server plus agent for callable filters. */
    static String defaultKey(MCPToolCacheKeyContext context) {
        MCPServer server = context.server();
        if (server.toolFilter() != null
                && server.toolFilter().callable() != null
                && context.agent() != null) {
            return server.name() + ":" + context.agent().name();
        }
        return server.name();
    }
}
