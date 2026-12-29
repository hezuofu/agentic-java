package io.agenticbox.testing;

import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import org.junit.jupiter.api.Test;

class ScriptedModelHelpersTest {

    @Test
    void assistantMessageCompactText() {
        Model.Item item = ScriptedModelHelpers.assistantMessage("hi");
        assertEquals(Model.Kind.ASSISTANT, item.kind());
        assertNull(item.id());
        assertNull(item.name());
        assertEquals("hi", item.data().textValue());
    }

    @Test
    void assistantMessageStructuredWithId() {
        Model.Item item = ScriptedModelHelpers.assistantMessage("hello", "item-1");
        assertEquals(Model.Kind.ASSISTANT, item.kind());
        assertEquals("item-1", item.data().get("id").asText());
        assertEquals("message", item.data().get("type").asText());
        assertEquals("output_text", item.data().get("content").get(0).get("type").asText());
        assertEquals("hello", item.data().get("content").get(0).get("text").asText());
    }

    @Test
    void functionCallFromJsonNode() {
        Model.Item item = ScriptedModelHelpers.functionCall("lookup",
                Agent.json(java.util.Map.of("q", "x")), "call-1");
        assertEquals(Model.Kind.TOOL_CALL, item.kind());
        assertEquals("call-1", item.id());
        assertEquals("lookup", item.name());
        assertEquals("x", item.data().get("q").asText());
    }

    @Test
    void functionCallFromJsonString() {
        Model.Item item = ScriptedModelHelpers.functionCall("lookup", "{\"q\":\"x\"}", "call-2");
        assertEquals("call-2", item.id());
        assertEquals("x", item.data().get("q").asText());
    }

    @Test
    void functionCallRejectsInvalidJson() {
        assertThrows(IllegalArgumentException.class,
                () -> ScriptedModelHelpers.functionCall("lookup", "{not-json", "call-3"));
    }
}
