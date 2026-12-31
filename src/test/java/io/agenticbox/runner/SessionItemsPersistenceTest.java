package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Covers the persistence normalisation ported from {@code runner/sessionItems.ts}. */
class SessionItemsPersistenceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    @Test
    void stripTransientCallIdsDropsProviderCallItemIds() throws Exception {
        JsonNode call = SessionItems.stripTransientCallIds(
                json("{\"type\":\"function_call\",\"id\":\"fc_1\",\"callId\":\"call_1\",\"name\":\"a\"}"));
        assertFalse(call.has("id"));
        assertEquals("call_1", call.get("callId").asText());

        JsonNode result = SessionItems.stripTransientCallIds(
                json("{\"type\":\"function_call_result\",\"id\":\"fr_1\",\"callId\":\"call_1\",\"output\":{\"k\":1}}"));
        assertFalse(result.has("id"));
        assertEquals(1, result.get("output").get("k").asInt());

        JsonNode reasoning = SessionItems.stripTransientCallIds(
                json("{\"type\":\"reasoning\",\"id\":\"rs_1\",\"summary\":[]}"));
        assertEquals("rs_1", reasoning.get("id").asText());
    }

    @Test
    void stripTransientCallIdsKeepsToolSearchItemIdWithoutCallId() throws Exception {
        JsonNode withoutCallId = SessionItems.stripTransientCallIds(
                json("{\"type\":\"tool_search_call\",\"id\":\"ts_1\",\"arguments\":{}}"));
        assertEquals("ts_1", withoutCallId.get("id").asText());

        JsonNode withCallId = SessionItems.stripTransientCallIds(
                json("{\"type\":\"tool_search_call\",\"id\":\"ts_1\",\"callId\":\"call_9\"}"));
        assertFalse(withCallId.has("id"));

        JsonNode withProviderCallId = SessionItems.stripTransientCallIds(
                json("{\"type\":\"tool_search_output\",\"id\":\"ts_2\",\"providerData\":{\"call_id\":\"call_10\"}}"));
        assertFalse(withProviderCallId.has("id"));
    }

    @Test
    void stripTransientCallIdsRecursesIntoArraysAndNestedObjects() throws Exception {
        JsonNode batch = SessionItems.stripTransientCallIds(
                json("[{\"type\":\"function_call\",\"id\":\"fc_1\",\"callId\":\"c\"},"
                        + "{\"wrapper\":{\"type\":\"function_call_result\",\"id\":\"fr_1\"}}]"));
        assertFalse(batch.get(0).has("id"));
        assertFalse(batch.get(1).get("wrapper").has("id"));
    }

    @Test
    void dedupeKeepsLatestPayloadAtEarliestAnchorForCalls() throws Exception {
        List<JsonNode> items = List.of(
                json("{\"type\":\"function_call\",\"callId\":\"call_1\",\"arguments\":\"old\"}"),
                json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"hi\"}"),
                json("{\"type\":\"function_call\",\"callId\":\"call_1\",\"arguments\":\"new\"}"));

        List<JsonNode> deduped = SessionItems.deduplicateAgentInputItemsPreferringLatest(items);

        assertEquals(2, deduped.size());
        assertEquals("new", deduped.get(0).get("arguments").asText());
        assertEquals("hi", deduped.get(1).get("content").asText());
    }

    @Test
    void dedupeLeavesUnidentifiedMessagesAlone() throws Exception {
        List<JsonNode> items = List.of(
                json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"a\"}"),
                json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"a\"}"));

        assertEquals(2, SessionItems.deduplicateAgentInputItemsPreferringLatest(items).size());
    }

    @Test
    void dedupeUsesResultCorrelationForOutputs() throws Exception {
        List<JsonNode> items = List.of(
                json("{\"type\":\"function_call_result\",\"callId\":\"call_1\",\"output\":\"old\"}"),
                json("{\"type\":\"function_call_result\",\"callId\":\"call_1\",\"output\":\"new\"}"));

        List<JsonNode> deduped = SessionItems.deduplicateAgentInputItemsPreferringLatest(items);

        assertEquals(1, deduped.size());
        assertEquals("new", deduped.get(0).get("output").asText());
    }

    @Test
    void deduplicationKeyExplainsWhyMessagesAreExempt() {
        assertNull(SessionItems.deduplicationKey(json("{\"type\":\"message\",\"role\":\"user\"}")));
        assertNull(SessionItems.deduplicationKey(json("{\"type\":\"reasoning\"}")));
        assertTrue(SessionItems.isCausalPrecursorItem(json("{\"type\":\"reasoning\"}")));
        assertTrue(SessionItems.isCausalPrecursorItem(json("{\"type\":\"compaction\"}")));
        assertFalse(SessionItems.isCausalPrecursorItem(json("{\"type\":\"message\",\"role\":\"user\"}")));
    }

    @Test
    void normalizeItemsForSessionPersistenceStripsThenDedupes() throws Exception {
        List<JsonNode> items = List.of(
                json("{\"type\":\"function_call\",\"id\":\"fc_1\",\"callId\":\"call_1\",\"arguments\":\"old\"}"),
                json("{\"type\":\"function_call\",\"id\":\"fc_1\",\"callId\":\"call_1\",\"arguments\":\"new\"}"),
                json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"hi\"}"));

        List<JsonNode> normalized = SessionItems.normalizeItemsForSessionPersistence(items);

        assertEquals(2, normalized.size());
        assertFalse(normalized.get(0).has("id"));
        assertEquals("new", normalized.get(0).get("arguments").asText());
        assertEquals("hi", normalized.get(1).get("content").asText());
    }

    @Test
    void sanitizeValueForSessionIsIdentityForJsonCarriers() throws Exception {
        JsonNode value = json("{\"data\":\"data:image/png;base64,AAAA\"}");
        assertEquals(value, SessionItems.sanitizeValueForSession(value));
    }
}
