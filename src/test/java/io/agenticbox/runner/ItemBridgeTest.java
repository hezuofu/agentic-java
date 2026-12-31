package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import io.agenticbox.types.ModelItem;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The bridge must be lossless: every protocol item the reference keeps typed has to survive a trip
 * through the legacy item and come back as the same item, and the legacy kind has to match what the
 * runner's dispatch already understands.
 */
class ItemBridgeTest {
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static ModelItem protocol(String text) {
        return ModelItem.decode(json(text));
    }

    @Test
    void messagesKeepTheirRoleAndPayload() {
        var system = protocol("{\"type\":\"message\",\"role\":\"system\",\"content\":\"be brief\"}");
        var assistant = protocol("{\"type\":\"message\",\"role\":\"assistant\",\"id\":\"msg_1\","
                + "\"status\":\"completed\",\"content\":[{\"type\":\"output_text\",\"text\":\"hi\"}]}");
        var user = protocol("{\"type\":\"message\",\"role\":\"user\",\"content\":\"hello\"}");

        assertEquals(Model.Kind.SYSTEM, ItemBridge.toLegacy(system).kind());
        assertEquals(Model.Kind.ASSISTANT, ItemBridge.toLegacy(assistant).kind());
        assertEquals(Model.Kind.USER, ItemBridge.toLegacy(user).kind());
        assertEquals(assistant, ItemBridge.toProtocol(ItemBridge.toLegacy(assistant)),
                "the message id survives in the payload");
    }

    @Test
    void functionCallsAreKeyedByTheirCallId() {
        var call = protocol("{\"type\":\"function_call\",\"callId\":\"c1\",\"name\":\"lookup\","
                + "\"status\":\"completed\",\"arguments\":\"{}\"}");
        var result = protocol("{\"type\":\"function_call_result\",\"callId\":\"c1\","
                + "\"name\":\"lookup\",\"status\":\"completed\",\"output\":\"found\"}");

        var legacyCall = ItemBridge.toLegacy(call);
        var legacyResult = ItemBridge.toLegacy(result);

        assertEquals(Model.Kind.TOOL_CALL, legacyCall.kind());
        assertEquals("c1", legacyCall.id());
        assertEquals("lookup", legacyCall.name());
        assertEquals(Model.Kind.TOOL_RESULT, legacyResult.kind());
        assertEquals("c1", legacyResult.id());
        assertEquals(call, ItemBridge.toProtocol(legacyCall));
        assertEquals(result, ItemBridge.toProtocol(legacyResult));
    }

    @Test
    void itemsWithNoLegacyVocabularyBecomeOther() {
        var reasoning = protocol("{\"type\":\"reasoning\",\"id\":\"rs_1\",\"content\":[]}");
        var compaction = protocol("{\"type\":\"compaction\",\"id\":\"cmp_1\","
                + "\"encrypted_content\":\"opaque\"}");
        var toolSearch = protocol("{\"type\":\"tool_search_output\",\"callId\":\"ts_1\","
                + "\"status\":\"completed\",\"tools\":[]}");

        for (var item : List.of(reasoning, compaction, toolSearch)) {
            var legacy = ItemBridge.toLegacy(item);
            assertEquals(Model.Kind.OTHER, legacy.kind(), item.type() + " has no legacy kind");
            assertEquals(item, ItemBridge.toProtocol(legacy), item.type() + " round-trips");
        }
    }

    @Test
    void hostedAndProgrammaticCallsRoundTrip() {
        var shell = protocol("{\"type\":\"shell_call\",\"callId\":\"sh_1\",\"status\":\"completed\","
                + "\"action\":{\"commands\":[\"ls\"],\"timeout_ms\":1000}}");
        var patch = protocol("{\"type\":\"apply_patch_call\",\"callId\":\"ap_1\","
                + "\"status\":\"completed\",\"operation\":{\"type\":\"create_file\","
                + "\"path\":\"a.txt\",\"diff\":\"+hi\"}}");
        var program = protocol("{\"type\":\"program\",\"callId\":\"pg_1\",\"code\":\"x\","
                + "\"fingerprint\":\"fp\"}");

        for (var item : List.of(shell, patch, program)) {
            assertEquals(Model.Kind.OTHER, ItemBridge.toLegacy(item).kind());
            assertEquals(item, ItemBridge.toProtocol(ItemBridge.toLegacy(item)));
        }
    }

    @Test
    void aBatchKeepsOrderAndIdentity() {
        var items = List.of(
                protocol("{\"type\":\"message\",\"role\":\"user\",\"content\":\"go\"}"),
                protocol("{\"type\":\"reasoning\",\"id\":\"rs_1\",\"content\":[]}"),
                protocol("{\"type\":\"function_call\",\"callId\":\"c1\",\"name\":\"lookup\","
                        + "\"status\":\"completed\",\"arguments\":\"{}\"}"),
                protocol("{\"type\":\"function_call_result\",\"callId\":\"c1\",\"name\":\"lookup\","
                        + "\"status\":\"completed\",\"output\":\"found\"}"));

        var legacy = ItemBridge.toLegacy(items);

        assertEquals(4, legacy.size());
        assertEquals(List.of(Model.Kind.USER, Model.Kind.OTHER, Model.Kind.TOOL_CALL,
                Model.Kind.TOOL_RESULT), legacy.stream().map(Model.Item::kind).toList());
        assertEquals(items, ItemBridge.toProtocol(legacy));
    }

    @Test
    void aLegacyItemWithoutAProtocolPayloadIsRejected() {
        var item = Model.Item.user("plain text");

        var failure = assertThrows(IllegalArgumentException.class, () -> ItemBridge.toProtocol(item));

        assertTrue(failure.getMessage().contains("protocol payload"), failure.getMessage());
    }

    @Test
    void anOtherItemKeysByItsOwnProtocolType() {
        var compaction = protocol("{\"type\":\"compaction\",\"id\":\"cmp_1\","
                + "\"encrypted_content\":\"opaque\"}");
        var legacy = ItemBridge.toLegacy(compaction);

        var key = io.agenticbox.memory.CompactionKeys.canonicalKey(legacy);

        assertTrue(key.contains("\"compaction\""), key);
        assertInstanceOf(ModelItem.CompactionItem.class, ItemBridge.toProtocol(legacy));
    }
}
