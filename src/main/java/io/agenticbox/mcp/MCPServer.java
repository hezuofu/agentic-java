package io.agenticbox.mcp;

import java.util.List;
import java.util.Map;

/**
 * An application-owned MCP server wrapper. The application drives the
 * lifecycle: {@link #connect()} (which performs MCP initialization), tool
 * discovery and invocation, resource and prompt access, cache invalidation,
 * and {@link #close()}.
 *
 * <p>This mirrors the surface of the TypeScript {@code MCPServer} plus the
 * resource extensions of {@code MCPServerWithResources}, and adds the prompt
 * capability the underlying Java MCP SDK exposes. Provider-hosted behavior is
 * deliberately out of scope: this wrapper only talks to the configured server.
 */
public interface MCPServer {
    /** Server name used for cache keys and diagnostics. */
    String name();

    /** Whether {@link #listTools()} caches its result between calls. */
    boolean cacheToolsList();

    /** Whether {@code structuredContent} is preferred as the model-visible output. */
    boolean useStructuredContent();

    /** Static or callable tool filter applied during discovery, if any. */
    MCPToolFilter toolFilter();

    /** Resolver for per-call MCP request metadata; null by default. */
    default MCPToolMetaResolver toolMetaResolver() { return null; }

    /** Guardrails applied to every function tool converted from this server. */
    default List<io.agenticbox.tool.ToolGuardrails.InputDefinition> toolInputGuardrails() {
        return List.of();
    }

    default List<io.agenticbox.tool.ToolGuardrails.OutputDefinition> toolOutputGuardrails() {
        return List.of();
    }

    /** Optional transport/invocation error formatter; null uses normal function-tool behavior. */
    default MCPToolErrorFunction errorFunction() { return null; }

    /**
     * Whether this server supplied an error-function value. The default treats
     * a non-null formatter as configured; option-based servers override this so
     * an explicitly configured null can override an agent-level formatter.
     */
    default boolean hasErrorFunction() { return errorFunction() != null; }

    /** True once {@link #connect()} has completed MCP initialization. */
    boolean isInitialized();

    /** Initialize the MCP session (spawn/connect the transport and send initialize). */
    void connect();

    /** Close the MCP session and release the transport. */
    void close();

    /** List all tools, following pagination up to the configured page budget. */
    List<MCPTool> listTools();

    /** Invoke a tool with the given arguments and optional {@code _meta}. */
    CallToolResult callTool(String toolName, Map<String, Object> arguments, Map<String, Object> meta);

    /** List all resources. */
    List<MCPResource> listResources();

    /** List resources starting from a pagination cursor. */
    List<MCPResource> listResources(String cursor);

    /** List all resource templates. */
    List<MCPResourceTemplate> listResourceTemplates();

    /** List resource templates starting from a pagination cursor. */
    List<MCPResourceTemplate> listResourceTemplates(String cursor);

    /** Read a resource by URI. */
    List<MCPResourceContent> readResource(String uri);

    /** List all prompts. */
    List<MCPPrompt> listPrompts();

    /** List prompts starting from a pagination cursor. */
    List<MCPPrompt> listPrompts(String cursor);

    /** Get a prompt by name with optional arguments. */
    GetPromptResult getPrompt(String name, Map<String, Object> arguments);

    /** Drop local and shared tool-list caches so the next {@link #listTools()} refetches. */
    void invalidateToolsCache();
}
