package io.agenticbox.items;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RunInputItemTest {

    private final Agent agent = Agent.builder("input-agent").build();
    private final ObjectMapper mapper = new ObjectMapper();

    private ModelItem.UserMessageItem raw() {
        return ModelItem.UserMessageItem.ofText("hello");
    }

    @Test void defaultsInputIdToRandomUuid() {
        RunInputItem item = new RunInputItem(raw(), agent);
        UUID parsed = UUID.fromString(item.inputId());
        assertEquals(parsed.toString(), item.inputId());
        assertNotNull(parsed);
    }

    @Test void preservesExplicitInputId() {
        ModelItem.UserMessageItem raw = raw();
        RunInputItem item = new RunInputItem(raw, agent, "input-1");
        assertEquals("input-1", item.inputId());
        assertEquals("input_item", item.type());
        assertSame(raw, item.rawItem());
    }

    @Test void toJsonContainsTypeRawItemAgentAndInputId() throws Exception {
        RunInputItem item = new RunInputItem(raw(), agent, "input-1");
        JsonNode json = item.toJson();
        assertEquals("input_item", json.path("type").asText());
        assertEquals("input-1", json.path("inputId").asText());
        assertEquals("input-agent", json.path("agent").path("name").asText());
        assertEquals("message", json.path("rawItem").path("type").asText());
        assertEquals("hello", json.path("rawItem").path("content").asText());
    }

    @Test void fromJsonRoundTrips() {
        RunInputItem original = new RunInputItem(raw(), agent, "input-9");
        RunInputItem rebuilt = RunInputItem.fromJson(original.toJson(), agent);
        assertEquals(original.type(), rebuilt.type());
        assertEquals(original.inputId(), rebuilt.inputId());
        assertEquals(original.agent().name(), rebuilt.agent().name());
        assertEquals(original.rawItem().toJson(), rebuilt.rawItem().toJson());
    }

    @Test void fromJsonGeneratesUuidWhenInputIdMissing() {
        ObjectNode json = mapper.createObjectNode();
        json.put("type", "input_item");
        json.set("rawItem", raw().toJson());
        json.set("agent", mapper.createObjectNode().put("name", "input-agent"));
        RunInputItem rebuilt = RunInputItem.fromJson(json, agent);
        assertNotNull(UUID.fromString(rebuilt.inputId()));
    }

    @Test void baseJsonOmitsRawItemWhenNull() {
        RunInputItem item = new RunInputItem(null, agent, "input-1");
        JsonNode json = item.toJson();
        assertFalse(json.has("rawItem"));
        assertEquals("input_item", json.path("type").asText());
    }
}
