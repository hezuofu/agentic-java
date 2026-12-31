package io.agenticbox.mcp;

/**
 * The resource-exposing MCP server surface, mirroring {@code MCPServerWithResources} in
 * {@code src/mcp.ts}.
 *
 * <p>Java's {@link MCPServer} already merged the resource methods, so this interface only adds
 * the TypeScript result-envelope forms on top and keeps the application-facing wrapper a single
 * type. Two names differ from TypeScript because Java cannot overload on return type:</p>
 * <ul>
 *   <li>{@code readResource(uri) → Promise<MCPReadResourceResult>} became
 *       {@link #readResourceContents(String)}, since {@link MCPServer#readResource(String)}
 *       already returns the bare content list.</li>
 *   <li>The params-object overloads are new methods rather than replacements, so a caller can
 *       still pass a bare cursor.</li>
 * </ul>
 */
public interface MCPServerWithResources extends MCPServer {

    /** Lists resources with a params object, returning the single-page envelope. */
    default MCPListResourcesResult listResources(MCPListResourcesParams params) {
        MCPListResourcesParams effective = params == null ? MCPListResourcesParams.EMPTY : params;
        return new MCPListResourcesResult(listResources(effective.cursor()), null);
    }

    /** Lists resource templates with a params object, returning the single-page envelope. */
    default MCPListResourceTemplatesResult listResourceTemplates(MCPListResourcesParams params) {
        MCPListResourcesParams effective = params == null ? MCPListResourcesParams.EMPTY : params;
        return new MCPListResourceTemplatesResult(listResourceTemplates(effective.cursor()), null);
    }

    /** Reads a resource and wraps the contents in the {@code MCPReadResourceResult} envelope. */
    default MCPReadResourceResult readResourceContents(String uri) {
        return MCPReadResourceResult.of(readResource(uri));
    }
}
