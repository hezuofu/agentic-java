package io.agenticbox.items;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RunToolCallOutputItemTest {

    private final Agent agent = Agent.builder("output-agent").build();
    private final ObjectMapper mapper = new ObjectMapper();

    private ModelItem.FunctionCallResultItem result() {
        return ModelItem.FunctionCallResultItem.ofString(
                null, "get_weather", "call-1", "completed", "sunny");
    }

    @Test void smartStringifiesStringOutput() {
        RunToolCallOutputItem item = new RunToolCallOutputItem(result(), agent, "sunny");
        assertEquals("sunny", item.toJson().path("output").asText());
        assertEquals("sunny", item.output());
    }

    @Test void smartStringifiesObjectOutput() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("temp", 72);
        payload.put("condition", "clear");
        RunToolCallOutputItem item = new RunToolCallOutputItem(result(), agent, payload);
        JsonNode json = item.toJson();
        assertEquals("{\"temp\":72,\"condition\":\"clear\"}", json.path("output").asText());
        assertSame(payload, item.output());
    }

    @Test void callIdPrefersCallIdOverId() {
        ModelItem.FunctionCallResultItem r = new ModelItem.FunctionCallResultItem(
                "id-9", "get_weather", null, "call-1", "completed", null,
                mapper.getNodeFactory().textNode("x"), null);
        RunToolCallOutputItem item = new RunToolCallOutputItem(r, agent, "x");
        assertEquals("call-1", item.callId());
    }

    @Test void toJsonIncludesCustomDataAndExecutionStatus() {
        ObjectNode customData = mapper.createObjectNode().put("k", "v");
        RunToolCallOutputItem item = new RunToolCallOutputItem(
                result(), agent, "sunny", customData, "executed");
        JsonNode json = item.toJson();
        assertEquals("executed", json.path("executionStatus").asText());
        assertEquals("v", json.path("customData").path("k").asText());
        assertEquals("output-agent", json.path("agent").path("name").asText());
    }

    @Test void rejectsUnsupportedRawItemType() {
        ModelItem.ReasoningItem reasoning = new ModelItem.ReasoningItem(null, null, null, null);
        assertThrows(IllegalArgumentException.class,
                () -> new RunToolCallOutputItem(reasoning, agent, "x"));
    }

    @Test void rejectsInvalidExecutionStatus() {
        assertThrows(IllegalArgumentException.class,
                () -> new RunToolCallOutputItem(result(), agent, "x", null, "not_executed"));
    }

    @Test void defensiveCopyOfCustomData() {
        ObjectNode customData = mapper.createObjectNode().put("k", "v");
        RunToolCallOutputItem item = new RunToolCallOutputItem(result(), agent, "x", customData, null);
        customData.put("k", "changed");
        assertEquals("v", item.customData().path("k").asText());
        // Mutating the returned copy must not affect the stored value.
        ((ObjectNode) item.customData()).put("k", "mutated");
        assertEquals("v", item.customData().path("k").asText());
    }

    @Test void fromJsonRoundTrips() {
        ObjectNode customData = mapper.createObjectNode().put("k", "v");
        RunToolCallOutputItem original =
                new RunToolCallOutputItem(result(), agent, "sunny", customData, "executed");
        RunToolCallOutputItem rebuilt = RunToolCallOutputItem.fromJson(original.toJson(), agent);
        assertEquals(original.output(), rebuilt.output());
        assertEquals(original.executionStatus(), rebuilt.executionStatus());
        assertEquals(original.customData(), rebuilt.customData());
        assertEquals(original.rawItem().toJson(), rebuilt.rawItem().toJson());
    }
}
