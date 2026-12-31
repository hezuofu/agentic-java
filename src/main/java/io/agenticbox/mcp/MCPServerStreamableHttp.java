package io.agenticbox.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import java.util.Objects;

/**
 * MCP server wrapper using the streamable HTTP transport. {@code url} is the
 * base endpoint and {@code endpoint} defaults to {@code /mcp}, matching the
 * configured Java MCP SDK transport. Session resumption is handled by the SDK
 * transport; the wrapper reconnects by building a fresh client on
 * {@link #connect()}.
 */
public final class MCPServerStreamableHttp extends AbstractMCPServer {
    private final String url;
    private final String endpoint;
    private final boolean resumableStreams;
    private final boolean openConnectionOnStartup;

    public MCPServerStreamableHttp(String url, String endpoint, boolean resumableStreams,
                                   boolean openConnectionOnStartup, MCPServerOptions options) {
        super(options.name() != null ? options.name() : "streamable-http: " + url, options);
        this.url = Objects.requireNonNull(url, "url");
        this.endpoint = endpoint != null ? endpoint : "/mcp";
        this.resumableStreams = resumableStreams;
        this.openConnectionOnStartup = openConnectionOnStartup;
    }

    public MCPServerStreamableHttp(String url, MCPServerOptions options) {
        this(url, null, false, false, options);
    }

    public String url() {
        return url;
    }

    public String endpoint() {
        return endpoint;
    }

    public boolean resumableStreams() {
        return resumableStreams;
    }

    public boolean openConnectionOnStartup() {
        return openConnectionOnStartup;
    }

    @Override
    protected McpSyncClient buildClient() {
        HttpClientStreamableHttpTransport.Builder builder = HttpClientStreamableHttpTransport.builder(url);
        if (endpoint != null) {
            builder.endpoint(endpoint);
        }
        builder.resumableStreams(resumableStreams);
        builder.openConnectionOnStartup(openConnectionOnStartup);
        return McpClient.sync(builder.build()).requestTimeout(requestTimeout()).build();
    }

    @Override
    protected String transportEndpoint() {
        return url;
    }

    @Override
    protected String transportLabel() {
        return "streamable HTTP";
    }
}
