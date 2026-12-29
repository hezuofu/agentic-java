package io.agenticbox.mcp;

import io.agenticbox.error.UserError;
import java.util.List;

/**
 * MCP tool filter. A filter is either static (allow/block lists) or callable.
 * A tool is kept when it is allowed (no allow list means everything is
 * allowed) and not blocked.
 */
public record MCPToolFilter(List<String> allowedToolNames, List<String> blockedToolNames,
                            MCPToolFilterCallable callable) {
    public MCPToolFilter {
        allowedToolNames = allowedToolNames == null ? List.of() : List.copyOf(allowedToolNames);
        blockedToolNames = blockedToolNames == null ? List.of() : List.copyOf(blockedToolNames);
        if (callable != null && (!allowedToolNames.isEmpty() || !blockedToolNames.isEmpty())) {
            throw new UserError("A callable MCP tool filter cannot also define allowed or blocked names");
        }
    }

    public MCPToolFilter(List<String> allowedToolNames, List<String> blockedToolNames) {
        this(allowedToolNames, blockedToolNames, null);
    }

    /** Creates a callable filter mirroring the TypeScript function form. */
    public static MCPToolFilter callable(MCPToolFilterCallable callable) {
        return new MCPToolFilter(List.of(), List.of(), callable);
    }

    /**
     * Convenience helper mirroring {@code createMCPToolStaticFilter}. Returns
     * {@code null} when neither list is configured.
     */
    public static MCPToolFilter createMCPToolStaticFilter(List<String> allowed, List<String> blocked) {
        if ((allowed == null || allowed.isEmpty()) && (blocked == null || blocked.isEmpty())) {
            return null;
        }
        return new MCPToolFilter(allowed, blocked);
    }
}
