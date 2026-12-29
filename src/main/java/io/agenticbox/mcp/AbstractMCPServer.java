package io.agenticbox.mcp;

import io.agenticbox.tool.ToolGuardrails;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shared client/lifecycle/pagination logic for the transport wrappers. Each
 * {@link #connect()} builds a fresh {@link McpSyncClient} (a fresh subprocess
 * or HTTP session), so {@link MCPServers} can reconnect by closing and
 * reconnecting the same wrapper instance.
 */
abstract class AbstractMCPServer implements MCPServer {
    private final String name;
    private final boolean cacheToolsList;
    private final boolean useStructuredContent;
    private final MCPToolFilter toolFilter;
    private final MCPToolMetaResolver toolMetaResolver;
    private final List<ToolGuardrails.InputDefinition> toolInputGuardrails;
    private final List<ToolGuardrails.OutputDefinition> toolOutputGuardrails;
    private final MCPToolErrorFunction errorFunction;
    private final boolean errorFunctionPresent;
    private final int maxListPages;
    private final Duration requestTimeout;

    protected volatile McpSyncClient client;
    protected volatile List<MCPTool> cachedTools;
    private long lifecycleGeneration;
    private int activeLifecycleOperations;

    AbstractMCPServer(String name, MCPServerOptions options) {
        this.name = name;
        this.cacheToolsList = options.cacheToolsList();
        this.useStructuredContent = options.useStructuredContent();
        this.toolFilter = options.toolFilter();
        this.toolMetaResolver = options.toolMetaResolver();
        this.toolInputGuardrails = options.toolInputGuardrails();
        this.toolOutputGuardrails = options.toolOutputGuardrails();
        this.errorFunction = options.errorFunction();
        this.errorFunctionPresent = options.errorFunctionPresent();
        this.maxListPages = options.maxListPages() > 0 ? options.maxListPages() : 64;
        this.requestTimeout = options.requestTimeout() == null ? Duration.ofSeconds(60) : options.requestTimeout();
    }

    protected Duration requestTimeout() {
        return requestTimeout;
    }

    /** Build a fresh transport and client; the caller initializes and stores it. */
    protected abstract McpSyncClient buildClient();

    @Override
    public String name() {
        return name;
    }

    @Override
    public boolean cacheToolsList() {
        return cacheToolsList;
    }

    @Override
    public boolean useStructuredContent() {
        return useStructuredContent;
    }

    @Override
    public MCPToolFilter toolFilter() {
        return toolFilter;
    }

    @Override
    public MCPToolMetaResolver toolMetaResolver() {
        return toolMetaResolver;
    }

    @Override
    public List<ToolGuardrails.InputDefinition> toolInputGuardrails() {
        return toolInputGuardrails;
    }

    @Override
    public List<ToolGuardrails.OutputDefinition> toolOutputGuardrails() {
        return toolOutputGuardrails;
    }

    @Override
    public MCPToolErrorFunction errorFunction() {
        return errorFunction;
    }

    @Override
    public boolean hasErrorFunction() {
        return errorFunctionPresent || errorFunction != null;
    }

    @Override
    public boolean isInitialized() {
        McpSyncClient c = client;
        return c != null && c.isInitialized();
    }

    @Override
    public void connect() {
        runLifecycleOperation(this::invalidateLocalToolsCache, () -> {
            McpSyncClient fresh = buildClient();
            try {
                fresh.initialize();
            } catch (RuntimeException e) {
                try {
                    fresh.close();
                } catch (RuntimeException ignored) {
                    // Preserve the initialization failure.
                }
                throw e;
            }
            this.client = fresh;
        });
    }

    @Override
    public void close() {
        runLifecycleOperation(this::invalidateLocalToolsCache, () -> {
            McpSyncClient c = this.client;
            this.client = null;
            if (c != null) {
                c.close();
            }
        });
    }

    private void runLifecycleOperation(Runnable invalidation, Runnable operation) {
        beginLifecycleOperation();
        Throwable failure = null;
        try {
            invalidation.run();
        } catch (RuntimeException ex) {
            failure = ex;
        }
        try {
            operation.run();
        } catch (RuntimeException ex) {
            if (failure == null) failure = ex;
            else failure.addSuppressed(ex);
        } finally {
            endLifecycleOperation();
        }
        if (failure instanceof RuntimeException runtime) throw runtime;
        if (failure instanceof Error error) throw error;
    }

    private synchronized void beginLifecycleOperation() {
        activeLifecycleOperations++;
        lifecycleGeneration++;
    }

    private synchronized void endLifecycleOperation() {
        activeLifecycleOperations--;
    }

    private synchronized long beginListing() {
        if (activeLifecycleOperations > 0) {
            throw new MCPServerException(
                    "Cannot list MCP tools while a server lifecycle operation is in progress");
        }
        return lifecycleGeneration;
    }

    private synchronized void assertListingIsCurrent(long generation) {
        if (activeLifecycleOperations > 0 || generation != lifecycleGeneration) {
            throw new MCPServerException("MCP tool listing became stale before it completed");
        }
    }

    protected McpSyncClient requireClient() {
        McpSyncClient c = client;
        if (c == null || !c.isInitialized()) {
            throw new MCPServerException("MCP server '" + name + "' is not initialized; call connect() first");
        }
        return c;
    }

    @Override
    public List<MCPTool> listTools() {
        List<MCPTool> cached = cachedTools;
        if (cacheToolsList && cached != null) {
            return List.copyOf(cached);
        }
        long listingGeneration = beginListing();
        McpSyncClient c = requireClient();
        List<MCPTool> tools = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<String> cursors = new HashSet<>();
        String cursor = null;
        int pages = 0;
        do {
            assertListingIsCurrent(listingGeneration);
            pages++;
            if (pages > maxListPages) {
                throw new MCPServerException(
                        "MCP tool listing exceeded maxListPages=" + maxListPages + " for server '" + name + "'");
            }
            McpSchema.ListToolsResult page = cursor == null ? c.listTools() : c.listTools(cursor);
            for (McpSchema.Tool tool : page.tools()) {
                if (!seen.add(tool.name())) {
                    throw new MCPServerException("Duplicate MCP tool name: " + tool.name());
                }
                tools.add(MCPTool.from(tool));
            }
            cursor = page.nextCursor();
            if (cursor != null && (pages >= maxListPages || !cursors.add(cursor))) {
                throw new MCPServerException(
                        "Invalid MCP tool pagination for server '" + name + "'");
            }
        } while (cursor != null);
        assertListingIsCurrent(listingGeneration);
        List<MCPTool> snapshot = List.copyOf(tools);
        if (cacheToolsList) {
            cachedTools = snapshot;
        }
        return snapshot;
    }

    @Override
    public CallToolResult callTool(String toolName, Map<String, Object> arguments, Map<String, Object> meta) {
        McpSyncClient c = requireClient();
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        McpSchema.CallToolRequest request = meta == null
                ? new McpSchema.CallToolRequest(toolName, args)
                : new McpSchema.CallToolRequest(toolName, args, meta);
        return CallToolResult.from(c.callTool(request));
    }

    @Override
    public List<MCPResource> listResources() {
        return listResources(null);
    }

    @Override
    public List<MCPResource> listResources(String cursor) {
        McpSyncClient c = requireClient();
        List<MCPResource> out = new ArrayList<>();
        Set<String> cursors = new HashSet<>();
        String current = cursor;
        int pages = 0;
        do {
            pages++;
            if (pages > maxListPages) {
                throw new MCPServerException(
                        "MCP resource listing exceeded maxListPages=" + maxListPages + " for server '" + name + "'");
            }
            McpSchema.ListResourcesResult page = current == null ? c.listResources() : c.listResources(current);
            for (McpSchema.Resource resource : page.resources()) {
                out.add(MCPResource.from(resource));
            }
            current = page.nextCursor();
            if (current != null && (pages >= maxListPages || !cursors.add(current))) {
                throw new MCPServerException("Invalid MCP resource pagination for server '" + name + "'");
            }
        } while (current != null);
        return List.copyOf(out);
    }

    @Override
    public List<MCPResourceTemplate> listResourceTemplates() {
        return listResourceTemplates(null);
    }

    @Override
    public List<MCPResourceTemplate> listResourceTemplates(String cursor) {
        McpSyncClient c = requireClient();
        List<MCPResourceTemplate> out = new ArrayList<>();
        Set<String> cursors = new HashSet<>();
        String current = cursor;
        int pages = 0;
        do {
            pages++;
            if (pages > maxListPages) {
                throw new MCPServerException(
                        "MCP resource template listing exceeded maxListPages=" + maxListPages + " for server '" + name + "'");
            }
            McpSchema.ListResourceTemplatesResult page = current == null
                    ? c.listResourceTemplates()
                    : c.listResourceTemplates(current);
            for (McpSchema.ResourceTemplate template : page.resourceTemplates()) {
                out.add(MCPResourceTemplate.from(template));
            }
            current = page.nextCursor();
            if (current != null && (pages >= maxListPages || !cursors.add(current))) {
                throw new MCPServerException("Invalid MCP resource template pagination for server '" + name + "'");
            }
        } while (current != null);
        return List.copyOf(out);
    }

    @Override
    public List<MCPResourceContent> readResource(String uri) {
        McpSyncClient c = requireClient();
        McpSchema.ReadResourceResult result = c.readResource(new McpSchema.ReadResourceRequest(uri));
        List<MCPResourceContent> out = new ArrayList<>();
        if (result.contents() != null) {
            for (McpSchema.ResourceContents contents : result.contents()) {
                out.add(MCPResourceContent.from(contents));
            }
        }
        return List.copyOf(out);
    }

    @Override
    public List<MCPPrompt> listPrompts() {
        return listPrompts(null);
    }

    @Override
    public List<MCPPrompt> listPrompts(String cursor) {
        McpSyncClient c = requireClient();
        List<MCPPrompt> out = new ArrayList<>();
        Set<String> cursors = new HashSet<>();
        String current = cursor;
        int pages = 0;
        do {
            pages++;
            if (pages > maxListPages) {
                throw new MCPServerException(
                        "MCP prompt listing exceeded maxListPages=" + maxListPages + " for server '" + name + "'");
            }
            McpSchema.ListPromptsResult page = current == null ? c.listPrompts() : c.listPrompts(current);
            for (McpSchema.Prompt prompt : page.prompts()) {
                out.add(MCPPrompt.from(prompt));
            }
            current = page.nextCursor();
            if (current != null && (pages >= maxListPages || !cursors.add(current))) {
                throw new MCPServerException("Invalid MCP prompt pagination for server '" + name + "'");
            }
        } while (current != null);
        return List.copyOf(out);
    }

    @Override
    public GetPromptResult getPrompt(String name, Map<String, Object> arguments) {
        McpSyncClient c = requireClient();
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        McpSchema.GetPromptRequest request = new McpSchema.GetPromptRequest(name, args);
        return GetPromptResult.from(c.getPrompt(request));
    }

    @Override
    public void invalidateToolsCache() {
        runLifecycleOperation(this::invalidateLocalToolsCache, () -> {});
    }

    private void invalidateLocalToolsCache() {
        this.cachedTools = null;
        MCPToolCache.clearDiscovery(name);
    }
}
