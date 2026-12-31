package io.agenticbox.mcp;

import java.util.concurrent.CancellationException;

/**
 * Endpoint-facing redaction helpers, mirroring {@code src/mcpLogging.ts}: a server name derived
 * from an HTTP endpoint must not carry credentials, query strings or fragments onto an external
 * surface (messages, traces, tool names), and a transport failure for such an endpoint is replaced
 * with a sanitized message instead of echoing the configured URL.
 *
 * <p>Both helpers share the endpoint classification with {@link MCPToolNames}, so a server name is
 * redacted the same way wherever it is shown.</p>
 */
public final class McpLogging {
    private McpLogging() {}

    /**
     * Mirrors {@code getMcpServerExternalName}: preserves ordinary names and credential-free HTTP
     * URLs, strips credentials, query strings and fragments from URL-derived names (keeping the
     * {@code sse: } / {@code streamable-http: } prefix), and fails closed for invalid URL-derived
     * names by returning {@code <redacted endpoint>}.
     */
    public static String getMcpServerExternalName(String name) {
        return MCPToolNames.externalServerName(name);
    }

    /**
     * Mirrors {@code sanitizeMcpTransportError}: returns {@code error} unchanged when the endpoint
     * is a valid credential-free HTTP URL; otherwise returns a new failure whose message names only
     * the redacted origin and path (or says the endpoint was invalid) and never includes the raw
     * endpoint. A sanitized failure keeps its cancellation classification, which the reference
     * expresses by carrying the cancellation error name over.
     *
     * @param error the transport failure that occurred
     * @param endpoint the configured endpoint the failure happened for
     * @param operation short operation label, e.g. {@code "SSE connect"}
     */
    public static Throwable sanitizeMcpTransportError(Throwable error, String endpoint, String operation) {
        MCPToolNames.EndpointRedaction info = MCPToolNames.endpointRedaction(endpoint);
        if (info == null) {
            return error;
        }
        boolean cancellation = isCancellation(error);
        String safeEndpoint = info.sensitive() ? " for " + info.baseUrl() : "";
        String redactionMessage = info.sensitive()
                ? "configured endpoint credentials were redacted."
                : "configured endpoint was invalid and was redacted.";
        String message = "MCP " + (operation == null ? "transport operation" : operation)
                + " failed" + safeEndpoint + "; " + redactionMessage;
        return cancellation
                ? new CancellationException(message)
                : new MCPServerException(message);
    }

    /**
     * Whether the sanitized failure must stay a cancellation, matching the reference keeping the
     * caller's cancellation error name. The JVM has no error-name slot, so the cancellation types
     * this port knows carry the distinction instead.
     */
    private static boolean isCancellation(Throwable error) {
        if (error == null) {
            return false;
        }
        if (error instanceof CancellationException
                || error instanceof MCPCallToolOptions.MCPCallAbortedException) {
            return true;
        }
        String type = error.getClass().getSimpleName();
        return "AbortError".equals(type) || "CanceledError".equals(type) || "CancelledError".equals(type);
    }
}
