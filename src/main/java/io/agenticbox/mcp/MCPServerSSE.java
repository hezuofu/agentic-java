package io.agenticbox.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import java.util.Objects;

/**
 * MCP server wrapper using the HTTP+SSE transport (the legacy SSE endpoint
 * protocol). {@code url} is the base endpoint and {@code sseEndpoint} defaults
 * to {@code /sse}, matching the configured Java MCP SDK transport.
 */
public final class MCPServerSSE extends AbstractMCPServer {
    private final String url;
    private final String sseEndpoint;

    public MCPServerSSE(String url, String sseEndpoint, MCPServerOptions options) {
        super(options.name() != null ? options.name() : "sse: " + url, options);
        this.url = Objects.requireNonNull(url, "url");
        this.sseEndpoint = sseEndpoint != null ? sseEndpoint : "/sse";
    }

    public MCPServerSSE(String url, MCPServerOptions options) {
        this(url, null, options);
    }

    public String url() {
        return url;
    }

    public String sseEndpoint() {
        return sseEndpoint;
    }

    @Override
    protected McpSyncClient buildClient() {
        HttpClientSseClientTransport.Builder builder = HttpClientSseClientTransport.builder(url);
        if (sseEndpoint != null) {
            builder.sseEndpoint(sseEndpoint);
        }
        return McpClient.sync(builder.build()).requestTimeout(requestTimeout()).build();
    }

    @Override
    protected String transportEndpoint() {
        return url;
    }

    @Override
    protected String transportLabel() {
        return "SSE";
    }
}
