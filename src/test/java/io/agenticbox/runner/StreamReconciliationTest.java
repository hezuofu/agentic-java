package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Model;
import io.agenticbox.model.CompletedResponse;
import io.agenticbox.model.StreamEvent;
import io.agenticbox.types.ModelItem;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Mirrors {@code runner/streamReconciliation.ts}: pending streamed calls and their abort payloads. */
class StreamReconciliationTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static StreamEvent raw(ObjectNode event) {
        return new StreamEvent.GenericItem(event, null, null);
    }

    private static ObjectNode rawEvent(String type, ObjectNode item) {
        ObjectNode event = JSON.createObjectNode();
        event.put("type", type);
        if (item != null) event.set("item", item);
        return event;
    }

    private static ObjectNode item(String type, String callId) {
        ObjectNode item = JSON.createObjectNode();
        item.put("type", type);
        if (callId != null) item.put("call_id", callId);
        return item;
    }

    private static StreamEvent completed(String responseId) {
        ObjectNode usage = JSON.createObjectNode();
        return new StreamEvent.ResponseCompleted(
                new CompletedResponse(responseId, "req", usage, null, JSON.createArrayNode()), null);
    }

    @Test
    void buildsAbortPayloadsInReferenceOrder() {
        var state = StreamReconciliation.createState();

        ObjectNode created = JSON.createObjectNode();
        created.put("type", "response.created");
        created.set("response", JSON.createObjectNode().put("id", "resp_1"));
        StreamReconciliation.recordStreamEvent(state, raw(created));
        assertEquals("resp_1", state.responseId());

        ObjectNode function = item("function_call", "call_1");
        function.put("name", "work");
        function.put("namespace", "tools");
        function.set("caller", JSON.createObjectNode().put("type", "direct"));
        StreamReconciliation.recordStreamEvent(state, raw(rawEvent("response.output_item.done", function)));

        ObjectNode clientShell = item("shell_call", "call_2");
        StreamReconciliation.recordStreamEvent(state, raw(rawEvent("response.output_item.done", clientShell)));

        ObjectNode hostedShell = item("shell_call", "call_hosted");
        hostedShell.set("environment", JSON.createObjectNode().put("type", "container"));
        StreamReconciliation.recordStreamEvent(state, raw(rawEvent("response.output_item.done", hostedShell)));

        ObjectNode patch = item("apply_patch_call", "call_3");
        StreamReconciliation.recordStreamEvent(state, raw(rawEvent("response.output_item.done", patch)));

        assertTrue(StreamReconciliation.shouldReconcileStreamAbort(state));
        assertEquals(List.of("call_1"), List.copyOf(state.pendingFunctionCalls().keySet()));
        assertEquals(List.of("call_2"), List.copyOf(state.pendingShellCalls().keySet()));

        List<ModelItem> input = StreamReconciliation.buildAbortReconciliationInput(state);
        assertEquals(3, input.size(), input.toString());

        JsonNode functionResult = input.get(0).toJson();
        assertEquals("function_call_result", functionResult.path("type").asText());
        assertEquals("call_1", functionResult.path("callId").asText());
        assertEquals("work", functionResult.path("name").asText());
        assertEquals("tools", functionResult.path("namespace").asText());
        assertEquals("incomplete", functionResult.path("status").asText());
        assertEquals("aborted", functionResult.path("output").path("text").asText());
        assertEquals("direct", functionResult.path("caller").path("type").asText());

        JsonNode shellResult = input.get(1).toJson();
        assertEquals("shell_call_output", shellResult.path("type").asText());
        assertEquals("call_2", shellResult.path("callId").asText());
        assertEquals("incomplete", shellResult.path("status").asText());
        assertEquals("aborted", shellResult.path("output").get(0).path("stderr").asText());
        assertEquals("timeout", shellResult.path("output").get(0).path("outcome").path("type").asText());

        JsonNode patchResult = input.get(2).toJson();
        assertEquals("apply_patch_call_output", patchResult.path("type").asText());
        assertEquals("failed", patchResult.path("status").asText());
        assertEquals("aborted", patchResult.path("output").asText());
    }

    @Test
    void callResultsDropTheirPendingEntries() {
        var state = StreamReconciliation.createState();
        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("function_call", "call_1"))));
        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("function_call_output", "call_1"))));
        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("apply_patch_call", "call_3"))));
        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("apply_patch_call_output", "call_3"))));
        assertFalse(StreamReconciliation.shouldReconcileStreamAbort(state));

        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("function_call", "call_9"))));
        assertTrue(StreamReconciliation.shouldReconcileStreamAbort(state));
        assertEquals(1, StreamReconciliation.buildAbortReconciliationInput(state).size());
    }

    @Test
    void programsCarrySyntheticOrReportedOutputIds() {
        var state = StreamReconciliation.createState();
        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("program", "prog_1"))));
        String generated = state.pendingProgramCalls().get("prog_1");
        assertTrue(generated.startsWith("prog_out_"), generated);
        assertFalse(generated.contains("-"), generated);

        ObjectNode added = item("program_output", "prog_2");
        added.put("id", "reported_out");
        StreamReconciliation.recordStreamEvent(state, raw(rawEvent("response.output_item.added", added)));
        assertEquals("reported_out", state.pendingProgramCalls().get("prog_2"));

        List<ModelItem> input = StreamReconciliation.buildAbortReconciliationInput(state);
        assertEquals(2, input.size());
        assertEquals("program_output", input.get(0).type());
        assertEquals("incomplete", input.get(0).toJson().path("status").asText());
        assertEquals("aborted", input.get(0).toJson().path("output").asText());
        assertEquals("reported_out", input.get(1).toJson().path("id").asText());

        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("program_output", "prog_2"))));
        assertEquals(List.of("prog_1"), List.copyOf(state.pendingProgramCalls().keySet()));
    }

    @Test
    void responseDoneAndCompletionClearPendingCalls() {
        var state = StreamReconciliation.createState();
        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("function_call", "call_1"))));
        StreamReconciliation.recordStreamEvent(state, completed("resp_done"));
        assertFalse(StreamReconciliation.shouldReconcileStreamAbort(state));
        assertEquals("resp_done", state.responseId());

        StreamReconciliation.recordStreamEvent(state,
                raw(rawEvent("response.output_item.done", item("function_call", "call_2"))));
        StreamReconciliation.markAbortReconciliationComplete(state,
                new Model.Response(List.of(Model.Item.assistant(io.agenticbox.Agent.json("ok"))),
                        Model.Usage.ZERO, "resp_repair", "req", null, null));
        assertFalse(StreamReconciliation.shouldReconcileStreamAbort(state));
        assertEquals("resp_repair", state.responseId());
        assertEquals("resp_repair", StreamReconciliation.getAbortReconciliationPreviousResponseId(
                state, "resp_request", null));

        StreamReconciliation.markAbortReconciliationComplete(state, null);
        assertEquals("resp_repair", state.responseId());
    }

    @Test
    void previousResponseIdPrefersTheRequestWhenTheServerOwnsTheConversation() {
        var state = StreamReconciliation.createState();
        ObjectNode created = JSON.createObjectNode();
        created.put("type", "response.created");
        created.set("response", JSON.createObjectNode().put("id", "resp_stream"));
        StreamReconciliation.recordStreamEvent(state, raw(created));

        assertEquals("resp_stream",
                StreamReconciliation.getAbortReconciliationPreviousResponseId(state, "resp_request", null));
        assertEquals("resp_request",
                StreamReconciliation.getAbortReconciliationPreviousResponseId(state, "resp_request", "conv_1"));

        var empty = StreamReconciliation.createState();
        assertNull(StreamReconciliation.getAbortReconciliationPreviousResponseId(empty, null, null));
        assertFalse(StreamReconciliation.shouldReconcileStreamAbort(empty));
    }

    @Test
    void computerAbortResultUsesTheFallbackScreenshot() {
        var result = StreamReconciliation.buildComputerAbortResult("call_c");
        JsonNode json = result.toJson();
        assertEquals("computer_call_result", json.path("type").asText());
        assertEquals(StreamReconciliation.COMPUTER_FALLBACK_SCREENSHOT_DATA_URL,
                json.path("output").path("data").asText());
        assertEquals("computer_screenshot", json.path("output").path("type").asText());
        assertEquals("incomplete", json.path("providerData").path("status").asText());
    }
}
