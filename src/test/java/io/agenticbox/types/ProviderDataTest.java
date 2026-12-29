package io.agenticbox.types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Construction and JSON round-trip tests for the {@link ProviderData} hosted MCP shapes. */
class ProviderDataTest {

    @Test
    void hostedMcpToolServerRoundTripsWithSnakeCaseKeys() {
        var tool = new ProviderData.HostedMCPTool("my-server", "https://example.com/mcp", null, "Bearer abc",
                Map.of("X-Custom", "v"), List.of("direct"), null, true, "desc", null, null);
        ObjectNode json = tool.toJson();
        assertEquals("mcp", json.path("type").asText());
        assertEquals("my-server", json.path("server_label").asText());
        assertEquals("https://example.com/mcp", json.path("server_url").asText());
        assertTrue(json.path("defer_loading").asBoolean());
        assertEquals("v", json.path("headers").path("X-Custom").asText());

        var parsed = ProviderData.HostedMCPTool.fromJson(json);
        assertEquals(tool.serverLabel(), parsed.serverLabel());
        assertEquals(tool.serverUrl(), parsed.serverUrl());
        assertEquals(tool.headers(), parsed.headers());
        assertEquals(tool.allowedCallers(), parsed.allowedCallers());
        assertEquals(tool.toJson(), parsed.toJson());
    }

    @Test
    void hostedMcpToolConnectorFactory() {
        var tool = ProviderData.HostedMCPTool.connector("connector-label", "connector-id");
        assertEquals("mcp", tool.type());
        assertEquals("connector-id", tool.connectorId());
        assertEquals(tool.toJson(), ProviderData.HostedMCPTool.fromJson(tool.toJson()).toJson());
    }

    @Test
    void hostedMcpListToolsRoundTrips() {
        ObjectNode schema = TypesJson.object();
        schema.put("type", "object");
        var list = new ProviderData.HostedMCPListTools("id-1", "server",
                List.of(new ProviderData.HostedMCPListTools.Tool("get_weather", schema, null, "Weather")), null);
        ObjectNode json = list.toJson();
        assertEquals("get_weather", json.path("tools").path(0).path("name").asText());
        var parsed = ProviderData.HostedMCPListTools.fromJson(json);
        assertEquals(list, parsed);
    }

    @Test
    void hostedMcpCallRoundTrips() {
        ObjectNode error = TypesJson.object();
        error.put("type", "http_error");
        error.put("status", 500);
        var call = new ProviderData.HostedMCPCall("call-1", "{\"q\":\"x\"}", "get_weather", "server", null, error);
        ObjectNode json = call.toJson();
        assertEquals("call-1", json.path("id").asText());
        assertEquals("server", json.path("server_label").asText());
        assertEquals(500, json.path("error").path("status").asInt());
        var parsed = ProviderData.HostedMCPCall.fromJson(json);
        assertEquals(call, parsed);
    }

    @Test
    void hostedMcpApprovalRequestRoundTrips() {
        var request = new ProviderData.HostedMCPApprovalRequest("req-1", "get_weather", "{}", "server");
        ObjectNode json = request.toJson();
        assertEquals("req-1", json.path("id").asText());
        assertEquals("server", json.path("server_label").asText());
        var parsed = ProviderData.HostedMCPApprovalRequest.fromJson(json);
        assertEquals(request, parsed);
    }

    @Test
    void hostedMcpApprovalResponseRoundTrips() {
        var response = new ProviderData.HostedMCPApprovalResponse("id-1", true, "req-1", "ok");
        ObjectNode json = response.toJson();
        assertEquals(true, json.path("approve").asBoolean());
        assertEquals("req-1", json.path("approval_request_id").asText());
        var parsed = ProviderData.HostedMCPApprovalResponse.fromJson(json);
        assertEquals(response, parsed);
    }

    @Test
    void approvalFunctionResult() throws Exception {
        ProviderData.HostedMCPApprovalFunction fn = (context, data) ->
                new ProviderData.HostedMCPApprovalFunction.ApprovalResult(true, "allowed");
        var result = fn.apply(null, null);
        assertTrue(result.approve());
        assertEquals("allowed", result.reason());
        assertFalse(new ProviderData.HostedMCPApprovalFunction.ApprovalResult(false, null).approve());
    }
}
