package io.agenticbox.mcp;

import io.agenticbox.tool.ToolGuardrails;
import java.time.Duration;
import java.util.List;

/**
 * Common connection and listing options shared by every MCP server transport
 * wrapper. The application owns the lifecycle: a server is connected with
 * {@link MCPServer#connect()} and released with {@link MCPServer#close()}.
 */
public class MCPServerOptions {
    private String name;
    private boolean cacheToolsList;
    private int maxListPages = 64;
    private Duration requestTimeout = Duration.ofSeconds(60);
    private MCPToolFilter toolFilter;
    private MCPToolMetaResolver toolMetaResolver;
    private boolean useStructuredContent;
    private List<ToolGuardrails.InputDefinition> toolInputGuardrails = List.of();
    private List<ToolGuardrails.OutputDefinition> toolOutputGuardrails = List.of();
    private MCPToolErrorFunction errorFunction;
    private boolean errorFunctionPresent;

    /** Optional explicit server name; a transport-derived name is used otherwise. */
    public MCPServerOptions name(String value) {
        this.name = value;
        return this;
    }

    /** Cache the advertised tool list so repeated {@link MCPServer#listTools()} calls avoid a round trip. */
    public MCPServerOptions cacheToolsList(boolean value) {
        this.cacheToolsList = value;
        return this;
    }

    /**
     * Maximum successful pages per automatic list call (positive integer,
     * default 64). A terminal page at the limit succeeds; another needed page
     * fails the listing without returning partial tools.
     */
    public MCPServerOptions maxListPages(int value) {
        this.maxListPages = value;
        return this;
    }

    /** Per-request timeout for the underlying Java MCP SDK client. */
    public MCPServerOptions requestTimeout(Duration value) {
        this.requestTimeout = value;
        return this;
    }

    /** Static or callable filter applied during discovery. */
    public MCPServerOptions toolFilter(MCPToolFilter value) {
        this.toolFilter = value;
        return this;
    }

    /** Installs a callable filter; discovery must supply a run context and agent. */
    public MCPServerOptions toolFilter(MCPToolFilterCallable value) {
        this.toolFilter = MCPToolFilter.callable(value);
        return this;
    }

    /** Supplies optional MCP request metadata for each tool invocation. */
    public MCPServerOptions toolMetaResolver(MCPToolMetaResolver value) {
        this.toolMetaResolver = value;
        return this;
    }

    /**
     * When true, MCP {@code structuredContent} is returned as the model-visible
     * tool output when the server provides it. Defaults to false to preserve the
     * content-based output behavior.
     */
    public MCPServerOptions useStructuredContent(boolean value) {
        this.useStructuredContent = value;
        return this;
    }

    /** Guardrails applied before every tool call exposed by this server. */
    public MCPServerOptions toolInputGuardrails(List<ToolGuardrails.InputDefinition> value) {
        this.toolInputGuardrails = value == null ? List.of() : List.copyOf(value);
        return this;
    }

    /** Guardrails applied to every tool result exposed by this server. */
    public MCPServerOptions toolOutputGuardrails(List<ToolGuardrails.OutputDefinition> value) {
        this.toolOutputGuardrails = value == null ? List.of() : List.copyOf(value);
        return this;
    }

    /** Formats invocation failures; an explicit null rethrows instead of using an agent formatter. */
    public MCPServerOptions errorFunction(MCPToolErrorFunction value) {
        this.errorFunction = value;
        this.errorFunctionPresent = true;
        return this;
    }

    public List<ToolGuardrails.InputDefinition> toolInputGuardrails() {
        return toolInputGuardrails;
    }

    public List<ToolGuardrails.OutputDefinition> toolOutputGuardrails() {
        return toolOutputGuardrails;
    }

    public MCPToolErrorFunction errorFunction() {
        return errorFunction;
    }

    public boolean errorFunctionPresent() {
        return errorFunctionPresent;
    }

    public String name() {
        return name;
    }

    public boolean cacheToolsList() {
        return cacheToolsList;
    }

    public int maxListPages() {
        return maxListPages;
    }

    public Duration requestTimeout() {
        return requestTimeout;
    }

    public MCPToolFilter toolFilter() {
        return toolFilter;
    }

    public MCPToolMetaResolver toolMetaResolver() {
        return toolMetaResolver;
    }

    public boolean useStructuredContent() {
        return useStructuredContent;
    }
}
