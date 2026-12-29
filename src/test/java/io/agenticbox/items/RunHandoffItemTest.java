package io.agenticbox.items;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import org.junit.jupiter.api.Test;

class RunHandoffItemTest {

    private final Agent source = Agent.builder("source-agent").build();
    private final Agent target = Agent.builder("target-agent").build();

    @Test void handoffCallWrapsFunctionCall() {
        ModelItem.FunctionCallItem call = new ModelItem.FunctionCallItem(
                null, "call-h", "handoff:target-agent", null, "completed",
                "{\"handoff\":\"target-agent\"}", null, null);
        RunHandoffCallItem item = new RunHandoffCallItem(call, source);
        assertEquals("handoff_call_item", item.type());
        assertEquals("source-agent", item.agent().name());
        assertEquals("handoff:target-agent", item.rawItem().name());
        JsonNode json = item.toJson();
        assertEquals("handoff_call_item", json.path("type").asText());
        assertEquals("source-agent", json.path("agent").path("name").asText());
    }

    @Test void handoffOutputCarriesSourceAndTargetAgents() {
        ModelItem.FunctionCallResultItem result = ModelItem.FunctionCallResultItem.ofString(
                null, "handoff:target-agent", "call-h", "completed", "");
        RunHandoffOutputItem item = new RunHandoffOutputItem(result, source, target);
        assertEquals("handoff_output_item", item.type());
        assertEquals("source-agent", item.sourceAgent().name());
        assertEquals("target-agent", item.targetAgent().name());
        JsonNode json = item.toJson();
        assertEquals("handoff_output_item", json.path("type").asText());
        assertEquals("source-agent", json.path("sourceAgent").path("name").asText());
        assertEquals("target-agent", json.path("targetAgent").path("name").asText());
    }

    @Test void handoffOutputFromJsonRequiresBothAgents() {
        ModelItem.FunctionCallResultItem result = ModelItem.FunctionCallResultItem.ofString(
                null, "handoff:target-agent", "call-h", "completed", "");
        RunHandoffOutputItem item = new RunHandoffOutputItem(result, source, target);
        RunHandoffOutputItem rebuilt = RunHandoffOutputItem.fromJson(item.toJson(), source, target);
        assertEquals(item.sourceAgent().name(), rebuilt.sourceAgent().name());
        assertEquals(item.targetAgent().name(), rebuilt.targetAgent().name());
        assertEquals(item.rawItem().toJson(), rebuilt.rawItem().toJson());
    }
}
