package io.agenticbox.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

class StreamEventTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode pd(String key, String value) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put(key, value);
        return node;
    }

    @Test
    void typeValuesMatchProtocol() {
        StreamEvent started = new StreamEvent.ResponseStarted(null);
        StreamEvent delta = new StreamEvent.OutputTextDelta("item-1", "hello", null);
        StreamEvent done = new StreamEvent.ResponseCompleted(
                new CompletedResponse("resp-1", "req-1", null, null, null), null);
        StreamEvent raw = new StreamEvent.GenericItem(MAPPER.createObjectNode(), null, null);

        assertEquals("response_started", started.type());
        assertEquals("output_text_delta", delta.type());
        assertEquals("response_done", done.type());
        assertEquals("model", raw.type());
    }

    @Test
    void outputTextDeltaCarriesItemIdDeltaAndProviderData() {
        StreamEvent.OutputTextDelta delta = new StreamEvent.OutputTextDelta("item-7", "world", pd("src", "provider"));
        assertEquals("item-7", delta.itemId());
        assertEquals("world", delta.delta());
        assertEquals("provider", delta.providerData().get("src").asText());
    }

    @Test
    void completedResponseCarriesResponsePayload() {
        StreamEvent.ResponseCompleted done = new StreamEvent.ResponseCompleted(
                new CompletedResponse("resp-9", "req-9", null, null, null), null);
        CompletedResponse response = done.response();
        assertEquals("resp-9", response.id());
        assertEquals("req-9", response.requestId());
    }

    @Test
    void genericItemCarriesRawEventAndToolInput() {
        ObjectNode rawEvent = pd("type", "response.created");
        JsonNode toolInput = pd("type", "start");
        StreamEvent.GenericItem item = new StreamEvent.GenericItem(rawEvent, toolInput, null);
        assertInstanceOf(ObjectNode.class, item.event());
        assertEquals("response.created", ((ObjectNode) item.event()).get("type").asText());
        assertEquals("start", item.toolInput().get("type").asText());
    }

    @Test
    void providerDataIsDefensivelyCopied() {
        ObjectNode original = pd("a", "1");
        StreamEvent.ResponseStarted started = new StreamEvent.ResponseStarted(original);
        original.put("a", "2");
        ((ObjectNode) started.providerData()).put("a", "3");
        assertEquals("1", started.providerData().get("a").asText());
    }

    @Test
    void emptyDeltaNormalizesToEmptyString() {
        StreamEvent.OutputTextDelta delta = new StreamEvent.OutputTextDelta("item-1", null, null);
        assertEquals("", delta.delta());
    }

    @Test
    void nullJsonFieldsRemainNull() {
        StreamEvent.ResponseStarted started = new StreamEvent.ResponseStarted(null);
        assertNull(started.providerData());
        CompletedResponse response = new CompletedResponse("id", null, null, null, null);
        assertNull(response.usage());
        assertNull(response.output());
    }
}
