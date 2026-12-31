package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Model;
import io.agenticbox.runner.AgentInputItems.ReasoningItemIdPolicy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Turning run items into reusable model input: output-only metadata goes, a null status goes, a
 * reasoning id goes when the policy says so, the payload is trimmed at its last compaction item, and
 * orphan calls are dropped.
 */
class AgentInputItemsOutputTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static List<String> types(List<JsonNode> items) {
        var types = new ArrayList<String>();
        for (JsonNode item : items) types.add(item.path("type").asText() + ":" + item.path("callId").asText());
        return types;
    }

    @Test
    void outputOnlyCreatedByMarkersAreStripped() {
        var message = json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"hi\","
                + "\"created_by\":\"assistant\"}");
        var shellOutput = json("{\"type\":\"shell_call_output\",\"callId\":\"sh_1\",\"output\":"
                + "[{\"created_by\":{\"name\":\"local\"},\"stdout\":\"a\"},{\"stderr\":\"b\"}]}");

        var strippedMessage = AgentInputItems.stripOutputOnlyCreatedBy(message);
        var strippedShell = AgentInputItems.stripOutputOnlyCreatedBy(shellOutput);

        assertFalse(strippedMessage.has("created_by"));
        assertEquals("hi", strippedMessage.path("content").asText());
        assertFalse(strippedShell.path("output").get(0).has("created_by"),
                "the per-chunk marker goes too: " + strippedShell);
        assertEquals("a", strippedShell.path("output").get(0).path("stdout").asText());
        assertEquals("b", strippedShell.path("output").get(1).path("stderr").asText());
    }

    @Test
    void anItemWithNothingToStripIsReturnedAsIs() {
        var plain = json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"hi\"}");
        var withStatus = json("{\"type\":\"function_call\",\"callId\":\"c1\",\"name\":\"x\","
                + "\"status\":\"completed\"}");

        assertSame(plain, AgentInputItems.stripOutputOnlyCreatedBy(plain));
        assertSame(withStatus, AgentInputItems.withoutNullStatus(withStatus),
                "a real status is never touched");
    }

    @Test
    void aNullStatusIsRemovedSoTheProviderDefaultApplies() {
        var item = json("{\"type\":\"function_call\",\"callId\":\"c1\",\"name\":\"x\",\"status\":null}");

        var shaped = AgentInputItems.withoutNullStatus(item);

        assertFalse(shaped.has("status"));
        assertEquals("c1", shaped.path("callId").asText());
    }

    @Test
    void theOmitPolicyDropsOnlyReasoningIds() {
        var reasoning = json("{\"type\":\"reasoning\",\"id\":\"rs_1\",\"content\":[]}");
        var message = json("{\"type\":\"message\",\"role\":\"assistant\",\"id\":\"msg_1\",\"content\":[]}");

        var omitted = AgentInputItems.stripReasoningItemIdForPolicy(reasoning, ReasoningItemIdPolicy.OMIT);
        var preserved = AgentInputItems.stripReasoningItemIdForPolicy(
                reasoning, ReasoningItemIdPolicy.PRESERVE);

        assertFalse(omitted.has("id"));
        assertEquals("rs_1", preserved.path("id").asText());
        assertEquals("msg_1", AgentInputItems
                .stripReasoningItemIdForPolicy(message, ReasoningItemIdPolicy.OMIT).path("id").asText(),
                "only reasoning items lose their id");
        assertTrue(AgentInputItems.stripReasoningItemIdForPolicy(reasoning, null).has("id"),
                "no policy behaves like preserve");
    }

    @Test
    void approvalPlaceholdersAreNotOutputItems() {
        var placeholder = json("{\"type\":\"tool_approval_item\",\"callId\":\"c1\"}");
        var message = json("{\"type\":\"message\",\"role\":\"assistant\",\"content\":[]}");

        var extracted = AgentInputItems.extractOutputItemsFromRunItems(
                List.of(placeholder, message), null);

        assertEquals(1, extracted.size());
        assertEquals("message", extracted.get(0).path("type").asText());
    }

    @Test
    void prepareModelInputItemsTrimsAndPrunesWhatItAppends() {
        var caller = json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"go\"}");
        var orphanCall = json("{\"type\":\"function_call\",\"callId\":\"c9\",\"name\":\"lookup\","
                + "\"status\":\"completed\"}");

        var prepared = AgentInputItems.prepareModelInputItems(List.of(caller), List.of(orphanCall), null);

        assertEquals(List.of("message:"), types(prepared),
                "the generated orphan call never reaches the next request");
    }

    @Test
    void itemsAdmittedOnResumeAreNotRunOutput() {
        var admitted = json("{\"type\":\"input_item\",\"item\":{\"type\":\"message\"}}");
        var message = json("{\"type\":\"message\",\"role\":\"assistant\",\"content\":[]}");

        var output = AgentInputItems.getRunOutput(List.of(admitted, message), null);

        assertEquals(List.of("message:"), types(output));
    }

    @Test
    void theLegacyOutputKeepsMatchedRowsAndCarriesTheShapedPayload() {
        var reasoning = new Model.Item(Model.Kind.OTHER, null, null,
                json("{\"type\":\"reasoning\",\"id\":\"rs_1\",\"content\":[]}"));
        var call = new Model.Item(Model.Kind.TOOL_CALL, "c1", "lookup", json("{}"));
        var result = new Model.Item(Model.Kind.TOOL_RESULT, "c1", "lookup", json("\"done\""));

        var output = AgentInputItems.outputItems(List.of(reasoning, call, result),
                ReasoningItemIdPolicy.OMIT);

        assertEquals(3, output.size(), "nothing is orphaned here: " + output);
        assertEquals(Model.Kind.OTHER, output.get(0).kind());
        assertFalse(output.get(0).data().has("id"), "the omit policy reached the reasoning row");
        assertEquals(Model.Kind.TOOL_CALL, output.get(1).kind());
        assertEquals("c1", output.get(1).id());
    }
}
