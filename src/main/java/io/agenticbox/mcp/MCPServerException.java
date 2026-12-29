package io.agenticbox.mcp;

/**
 * Signals a lifecycle, listing, or invocation failure in the MCP client
 * wrappers ({@link MCPServerStdio}, {@link MCPServerSSE},
 * {@link MCPServerStreamableHttp}) or the {@link MCPServers} manager.
 */
public class MCPServerException extends RuntimeException {
    public MCPServerException(String message) {
        super(message);
    }

    public MCPServerException(String message, Throwable cause) {
        super(message, cause);
    }
}
