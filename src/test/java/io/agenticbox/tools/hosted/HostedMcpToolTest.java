package io.agenticbox.tools.hosted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import io.agenticbox.serialization.SerializedTool;
import org.junit.jupiter.api.Test;

/**
 * Pins the hosted MCP tool definition: the provider-data normalization of {@code hostedMcpTool}
 * (server/connector branches, require-approval three-state, allowed tools and callers) and the
 * model-facing spec derived from it.
 */
class HostedMcpToolTest {

    private static JsonNode definition(HostedMcpTool tool) {
        return tool.data().toJson();
    }

    @Test
    void defaultPolicyNormalizesToRequireApprovalNeverAndDropsTheCallback() {
        var tool = HostedMcpTool.builder()
                .serverLabel("srv")
                .serverUrl("https://mcp.example.com")
                .onApproval((context, data) -> null)
                .build();
        var json = definition(tool);
        assertEquals("mcp", json.path("type").asText());
        assertEquals("srv", json.path("server_label").asText());
        assertEquals("https://mcp.example.com", json.path("server_url").asText());
        assertEquals("never", json.path("require_approval").asText());
        assertNull(tool.onApproval(), "the 'never' branch drops the approval callback");
    }

    @Test
    void alwaysPolicyKeepsTheCallback() {
        HostedMcpTool tool = HostedMcpTool.builder()
                .serverLabel("srv")
                .serverUrl("https://mcp.example.com")
                .authorization("Bearer t")
                .requireApproval(com.fasterxml.jackson.databind.node.TextNode.valueOf("always"))
                .onApproval((context, data) -> null)
                .build();
        var json = definition(tool);
        assertEquals("always", json.path("require_approval").asText());
        assertEquals("Bearer t", json.path("authorization").asText());
        assertTrue(tool.onApproval() != null);
    }

    @Test
    void filterPolicyNormalizesToTheSnakeCaseWireShape() {
        var tool = HostedMcpTool.builder()
                .serverLabel("srv")
                .connectorId("conn_1")
                .requireApproval(Agent.json(java.util.Map.of(
                        "always", java.util.Map.of("toolNames", java.util.List.of("write")),
                        "never", java.util.Map.of("readOnly", true))))
                .build();
        var json = definition(tool);
        assertEquals("conn_1", json.path("connector_id").asText());
        assertNull(json.get("server_url"));
        var requireApproval = json.path("require_approval");
        assertTrue(requireApproval.isObject());
        assertEquals(java.util.List.of("write"), toJsonList(requireApproval.path("always").path("tool_names")));
        assertTrue(requireApproval.path("never").path("read_only").asBoolean());
    }

    @Test
    void allowedToolsAndCallersTravelInTheProviderData() {
        var tool = HostedMcpTool.builder()
                .serverLabel("srv")
                .serverUrl("https://mcp.example.com")
                .allowedTools(java.util.List.of("get_weather", "get_time"))
                .allowedCallers(java.util.List.of(ToolAllowedCaller.DIRECT))
                .deferLoading(true)
                .serverDescription("demo")
                .headers(java.util.Map.of("X-Auth", "t"))
                .build();
        var json = definition(tool);
        assertEquals(2, json.path("allowed_tools").path("tool_names").size());
        assertEquals("get_weather", json.path("allowed_tools").path("tool_names").get(0).asText());
        assertEquals("direct", json.path("allowed_callers").get(0).asText());
        assertTrue(json.path("defer_loading").asBoolean());
        assertEquals("demo", json.path("server_description").asText());
        assertEquals("t", json.path("headers").path("X-Auth").asText());
    }

    @Test
    void invalidInputsFailWithReferenceMessages() {
        assertThrows(UserError.class, () -> HostedMcpTool.builder().build(),
                "a missing server label is rejected");
        var builder = HostedMcpTool.builder().serverLabel("srv");
        builder.requireApproval(com.fasterxml.jackson.databind.node.TextNode.valueOf("sometimes"));
        assertThrows(UserError.class, builder::build,
                "an unknown requireApproval string is rejected");
        assertThrows(UserError.class,
                () -> HostedMcpTool.builder().serverLabel("srv")
                        .allowedCallers(java.util.List.of()).build(),
                "an empty callers list is rejected");
    }

    @Test
    void theDerivedSpecCarriesTheHostedDefinitionAsProviderData() {
        var tool = HostedMcpTool.server("srv", "https://mcp.example.com");
        var hosted = Agent.Hosted.of(tool);
        Model.ToolSpec spec = hosted.spec();
        assertEquals("hosted_mcp", spec.name());
        assertFalse(spec.strict());
        var providerData = spec.providerData();
        assertEquals("hosted_tool", providerData.path("type").asText());
        assertEquals("hosted_mcp", providerData.path("name").asText());
        var nested = providerData.path("providerData");
        assertEquals("mcp", nested.path("type").asText());
        assertEquals("srv", nested.path("server_label").asText());
        assertEquals("never", nested.path("require_approval").asText());
        // The definition round-trips through the open hosted branch of the serialized union.
        var parsed = SerializedTool.parse(providerData);
        assertEquals("hosted_tool", parsed.type());
        assertEquals("hosted_mcp", parsed.name());
    }

    private static java.util.List<String> toJsonList(JsonNode array) {
        var names = new java.util.ArrayList<String>();
        if (array != null && array.isArray()) {
            for (var name : array) {
                names.add(name.asText());
            }
        }
        return names;
    }
}
