package io.agenticbox.items;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import org.junit.jupiter.api.Test;

class RunToolCallItemTest {

    private final Agent agent = Agent.builder("tool-agent").build();

    @Test void programCallToolNameIsProgrammaticToolCalling() {
        ModelItem.ProgramCallItem program =
                new ModelItem.ProgramCallItem("p1", "call-p", "console.log(1)", "fp");
        RunToolCallItem item = new RunToolCallItem(program, agent);
        assertEquals("programmatic_tool_calling", item.toolName());
    }

    @Test void functionCallToolNameReadsName() {
        ModelItem.FunctionCallItem call = new ModelItem.FunctionCallItem(
                null, "call-1", "get_weather", null, "completed", "{}", null, null);
        RunToolCallItem item = new RunToolCallItem(call, agent);
        assertEquals("get_weather", item.toolName());
    }

    @Test void hostedToolCallToolNameReadsName() {
        ModelItem.HostedToolCallItem call = new ModelItem.HostedToolCallItem(
                null, "mcp__github__issue", "{}", "completed", null, null, null);
        RunToolCallItem item = new RunToolCallItem(call, agent);
        assertEquals("mcp__github__issue", item.toolName());
    }

    @Test void callIdPrefersCallIdOverId() {
        ModelItem.FunctionCallItem call = new ModelItem.FunctionCallItem(
                "id-0", "call-1", "get_weather", null, "completed", "{}", null, null);
        RunToolCallItem item = new RunToolCallItem(call, agent);
        assertEquals("call-1", item.callId());
    }

    @Test void callIdFallsBackToId() {
        // Hosted tool calls carry no callId, so the getter falls back to the item id.
        ModelItem.HostedToolCallItem call = new ModelItem.HostedToolCallItem(
                "id-7", "web_search", "{}", "completed", null, null, null);
        RunToolCallItem item = new RunToolCallItem(call, agent);
        assertEquals("id-7", item.callId());
    }

    @Test void toJsonOmitsFunctionToolStateKeyWhenAbsent() {
        RunToolCallItem item = new RunToolCallItem(
                new ModelItem.FunctionCallItem(
                        null, "call-1", "get_weather", null, "completed", "{}", null, null),
                agent);
        JsonNode json = item.toJson();
        assertEquals("tool_call_item", json.path("type").asText());
        assertEquals("tool-agent", json.path("agent").path("name").asText());
        assertFalse(json.has("functionToolStateKey"));
    }

    @Test void toJsonIncludesFunctionToolStateKeyWhenPresent() {
        RunToolCallItem item = new RunToolCallItem(
                new ModelItem.FunctionCallItem(
                        null, "call-1", "get_weather", null, "completed", "{}", null, null),
                agent,
                "[\"bare\",\"get_weather\"]");
        JsonNode json = item.toJson();
        assertEquals("[\"bare\",\"get_weather\"]", json.path("functionToolStateKey").asText());
    }

    @Test void rawToolCallItemReturnsTypedView() {
        ModelItem.FunctionCallItem call = new ModelItem.FunctionCallItem(
                null, "call-1", "get_weather", null, "completed", "{}", null, null);
        RunToolCallItem item = new RunToolCallItem(call, agent);
        assertSame(call, item.rawToolCallItem());
        assertEquals(call.type(), item.rawItem().type());
    }

    @Test void fromJsonRoundTrips() {
        RunToolCallItem original = new RunToolCallItem(
                new ModelItem.FunctionCallItem(
                        null, "call-1", "get_weather", null, "completed", "{}", null, null),
                agent,
                "[\"bare\",\"get_weather\"]");
        RunToolCallItem rebuilt = RunToolCallItem.fromJson(original.toJson(), agent);
        assertEquals(original.toolName(), rebuilt.toolName());
        assertEquals(original.callId(), rebuilt.callId());
        assertEquals(original.functionToolStateKey(), rebuilt.functionToolStateKey());
        assertEquals(original.rawItem().toJson(), rebuilt.rawItem().toJson());
    }
}
