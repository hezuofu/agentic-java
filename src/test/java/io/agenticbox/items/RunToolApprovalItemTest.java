package io.agenticbox.items;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import org.junit.jupiter.api.Test;

class RunToolApprovalItemTest {

    private final Agent agent = Agent.builder("approval-agent").build();
    private final ObjectMapper mapper = new ObjectMapper();

    private ModelItem.FunctionCallItem functionCall(String id, String callId, String name,
                                                    String namespace, String arguments) {
        return new ModelItem.FunctionCallItem(id, callId, name, namespace, "completed", arguments, null, null);
    }

    @Test void explicitToolNameWinsOverDefault() {
        ModelItem.FunctionCallItem call = functionCall(null, "call-1", "get_weather", "tools", "{}");
        RunToolApprovalItem item = new RunToolApprovalItem(call, agent, "custom", null);
        assertEquals("custom", item.toolName());
        assertEquals("custom", item.name());
    }

    @Test void functionCallQualifiedToolNameDefault() {
        ModelItem.FunctionCallItem call = functionCall(null, "call-1", "get_weather", "tools", "{}");
        RunToolApprovalItem item = new RunToolApprovalItem(call, agent);
        assertEquals("tools.get_weather", item.toolName());
        assertEquals("tools.get_weather", item.name());
        assertEquals("[\"namespaced\",\"tools\",\"get_weather\"]", item.functionToolStateKey());
    }

    @Test void functionCallBareToolNameWhenNamespaceEqualsName() {
        ModelItem.FunctionCallItem call = functionCall(null, "call-1", "my_tool", "my_tool", "{}");
        RunToolApprovalItem item = new RunToolApprovalItem(call, agent);
        assertEquals("my_tool", item.toolName());
        assertEquals("[\"deferred_top_level\",\"my_tool\"]", item.functionToolStateKey());
    }

    @Test void functionCallBareToolNameWhenNoNamespace() {
        ModelItem.FunctionCallItem call = functionCall(null, "call-1", "get_weather", null, "{}");
        RunToolApprovalItem item = new RunToolApprovalItem(call, agent);
        assertEquals("get_weather", item.toolName());
        assertEquals("[\"bare\",\"get_weather\"]", item.functionToolStateKey());
    }

    @Test void functionCallArgumentsReadFromRawItem() {
        ModelItem.FunctionCallItem call = functionCall(null, "call-1", "get_weather", null, "{\"q\":\"paris\"}");
        RunToolApprovalItem item = new RunToolApprovalItem(call, agent);
        assertEquals("{\"q\":\"paris\"}", item.arguments());
    }

    @Test void hostedMcpApprovalArgumentsReadFromProviderData() {
        ObjectNode providerData = mapper.createObjectNode();
        providerData.put("type", "mcp_approval_request");
        providerData.put("server_label", "github");
        providerData.put("name", "mcp__github__create_issue");
        providerData.put("arguments", "{\"title\":\"bug\"}");
        ModelItem.HostedToolCallItem hosted = new ModelItem.HostedToolCallItem(
                null, "mcp__github__create_issue", null, "completed", null, null, providerData);
        RunToolApprovalItem item = new RunToolApprovalItem(hosted, agent);
        assertEquals("mcp__github__create_issue", item.toolName());
        assertEquals("{\"title\":\"bug\"}", item.arguments());
    }

    @Test void hostedToolCallWithoutApprovalIdentityReadsOwnArguments() {
        ModelItem.HostedToolCallItem hosted = new ModelItem.HostedToolCallItem(
                null, "web_search", "{\"q\":\"x\"}", "completed", null, null, null);
        RunToolApprovalItem item = new RunToolApprovalItem(hosted, agent);
        assertEquals("{\"q\":\"x\"}", item.arguments());
    }

    @Test void nonFunctionCallItemHasNoFunctionToolStateKey() {
        ModelItem.HostedToolCallItem hosted = new ModelItem.HostedToolCallItem(
                null, "web_search", "{}", "completed", null, null, null);
        RunToolApprovalItem item = new RunToolApprovalItem(hosted, agent);
        assertNull(item.functionToolStateKey());
    }

    @Test void rejectsUnsupportedRawItemType() {
        ModelItem.ToolSearchCallItem search = new ModelItem.ToolSearchCallItem(
                null, "s1", "s1", "client", null, "completed", null);
        assertThrows(IllegalArgumentException.class,
                () -> new RunToolApprovalItem(search, agent));
    }

    @Test void toJsonAndFromJsonRoundTrip() {
        ModelItem.FunctionCallItem call = functionCall(null, "call-1", "get_weather", "tools", "{}");
        RunToolApprovalItem original = new RunToolApprovalItem(call, agent);
        ObjectNode json = original.toJson();
        assertEquals("tool_approval_item", json.path("type").asText());
        assertEquals("tools.get_weather", json.path("toolName").asText());
        RunToolApprovalItem rebuilt = RunToolApprovalItem.fromJson(json, agent);
        assertEquals(original.toolName(), rebuilt.toolName());
        assertEquals(original.functionToolStateKey(), rebuilt.functionToolStateKey());
        assertEquals(original.name(), rebuilt.name());
        assertEquals(original.rawItem().toJson(), rebuilt.rawItem().toJson());
    }
}
