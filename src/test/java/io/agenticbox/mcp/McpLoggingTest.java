package io.agenticbox.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.modelcontextprotocol.client.McpSyncClient;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code mcpLogging.test.ts}: endpoint-derived server names lose credentials, query
 * strings and fragments, invalid URL-derived names fail closed, and transport failures for such
 * endpoints are replaced with a sanitized message.
 */
class McpLoggingTest {

    @Test
    void removesCredentialsQueryStringsAndFragmentsFromUrlDerivedNames() {
        assertEquals("streamable-http: https://example.test:8443/mcp",
                McpLogging.getMcpServerExternalName(
                        "streamable-http: https://user:password@example.test:8443/mcp?token=secret#fragment"));
        assertEquals("sse: https://example.test/events",
                McpLogging.getMcpServerExternalName("sse: https://example.test/events?api_key=secret"));
    }

    @Test
    void preservesOrdinaryServerNames() {
        assertEquals("diagnostic-server", McpLogging.getMcpServerExternalName("diagnostic-server"));
    }

    @Test
    void preservesTheExactSpellingOfCredentialFreeHttpUrls() {
        String prefixed = "streamable-http: https://EXAMPLE.test:443/mcp";
        String direct = "https://EXAMPLE.test:443/mcp";

        assertEquals(prefixed, McpLogging.getMcpServerExternalName(prefixed));
        assertEquals(direct, McpLogging.getMcpServerExternalName(direct));
    }

    @Test
    void failsClosedForInvalidUrlDerivedNames() {
        assertEquals("sse: <redacted endpoint>",
                McpLogging.getMcpServerExternalName("sse: not an absolute URL"));
        String invalidCredentialed = "https://user:password@";
        assertEquals("<redacted endpoint>", McpLogging.getMcpServerExternalName(invalidCredentialed));
        String whitespacePrefixed = " https://user:password@";
        assertEquals("<redacted endpoint>", McpLogging.getMcpServerExternalName(whitespacePrefixed));
    }

    @Test
    void sanitizesDirectHttpUrlsAndPreservesIpv6HostsPortsAndPaths() {
        assertEquals("https://[2001:db8::1]:8443/mcp",
                McpLogging.getMcpServerExternalName(
                        "https://user:password@[2001:db8::1]:8443/mcp?token=secret#fragment"));
    }

    @Test
    void leavesTheFailureUntouchedForACredentialFreeEndpoint() {
        RuntimeException original = new IllegalStateException("boom");

        Throwable result = McpLogging.sanitizeMcpTransportError(
                original, "https://example.test/events", "SSE connect");

        assertSame(original, result, "a clean endpoint has nothing to redact");
    }

    @Test
    void sanitizesASensitiveEndpointWithoutEchoingItsCredentials() {
        RuntimeException original = new IllegalStateException("connect to https://user:secret@example.test failed");

        Throwable result = McpLogging.sanitizeMcpTransportError(
                original, "https://user:secret@example.test:8443/mcp?token=secret#frag", "SSE connect");

        assertNotSame(original, result);
        assertInstanceOf(MCPServerException.class, result);
        assertEquals("MCP SSE connect failed for https://example.test:8443/mcp; "
                + "configured endpoint credentials were redacted.", result.getMessage());
        assertFalse(result.getMessage().contains("secret"), result.getMessage());
    }

    @Test
    void sanitizesAnInvalidEndpoint() {
        Throwable result = McpLogging.sanitizeMcpTransportError(
                new IllegalStateException("boom"), "not a url", "streamable HTTP list tools");

        assertInstanceOf(MCPServerException.class, result);
        assertEquals("MCP streamable HTTP list tools failed; configured endpoint was invalid and was redacted.",
                result.getMessage());
    }

    @Test
    void keepsTheCancellationClassificationAfterSanitizing() {
        Throwable result = McpLogging.sanitizeMcpTransportError(
                new CancellationException("caller aborted"),
                "https://example.test/events?api_key=secret", "SSE tool call");

        assertInstanceOf(CancellationException.class, result);
        assertEquals("MCP SSE tool call failed for https://example.test/events; "
                + "configured endpoint credentials were redacted.", result.getMessage());
    }

    @Test
    void serverErrorsReportTheRedactedExternalName() {
        MCPServerSSE server = new MCPServerSSE(
                "https://example.test/events?api_key=secret", new MCPServerOptions());

        MCPServerException failure = assertThrows(MCPServerException.class, server::listTools);

        assertTrue(failure.getMessage().contains("'sse: https://example.test/events'"), failure.getMessage());
        assertFalse(failure.getMessage().contains("api_key"), failure.getMessage());
    }

    @Test
    void theTransportWrapperSanitizesFailuresAgainstItsOwnEndpoint() {
        ProbeServer sensitive = new ProbeServer(
                "https://user:secret@example.test:8443/mcp?token=secret", "SSE");
        RuntimeException sanitized = sensitive.sanitize(new IllegalStateException("boom"), "connect");
        assertEquals("MCP SSE connect failed for https://example.test:8443/mcp; "
                + "configured endpoint credentials were redacted.", sanitized.getMessage());

        ProbeServer invalid = new ProbeServer("not a url", "streamable HTTP");
        RuntimeException redacted = invalid.sanitize(new IllegalStateException("boom"), "list tools");
        assertEquals("MCP streamable HTTP list tools failed; configured endpoint was invalid and was redacted.",
                redacted.getMessage());

        ProbeServer clean = new ProbeServer("https://example.test/events", "SSE");
        RuntimeException original = new IllegalStateException("boom");
        assertSame(original, clean.sanitize(original, "connect"),
                "a credential-free endpoint keeps the original failure");
    }

    /** Minimal transport wrapper exposing the protected sanitization seam. */
    private static final class ProbeServer extends AbstractMCPServer {
        private final String endpoint;
        private final String label;

        ProbeServer(String endpoint, String label) {
            super("probe", new MCPServerOptions());
            this.endpoint = endpoint;
            this.label = label;
        }

        @Override protected McpSyncClient buildClient() {
            throw new UnsupportedOperationException();
        }

        @Override protected String transportEndpoint() { return endpoint; }

        @Override protected String transportLabel() { return label; }

        RuntimeException sanitize(RuntimeException failure, String operation) {
            return sanitizeTransportFailure(failure, operation);
        }
    }
}
