package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Model;
import io.agenticbox.model.StreamEvent;
import io.agenticbox.types.Content;
import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tracks the tool calls a streamed model call announced so an aborted stream can be closed with
 * synthetic results instead of leaving dangling calls in the conversation.
 *
 * <p>Mirrors {@code runner/streamReconciliation.ts}: the same state shape, the same raw-event
 * bookkeeping ({@code response.created}, {@code response.output_item.added} for program output,
 * {@code response.output_item.done} for calls and their results), and the same abort payloads
 * ({@code function_call_result} with {@code "aborted"} text, {@code shell_call_output} with a
 * timeout outcome, {@code apply_patch_call_output} with status {@code failed}, and a
 * {@code program_output} marked {@code incomplete}). Output order is functions, shells,
 * apply-patch, programs, as in the reference.
 */
public final class StreamReconciliation {

    /**
     * 1x1 transparent PNG data URL used when a computer result requires an image but cancellation
     * prevents the SDK from capturing the current screen.
     */
    public static final String COMPUTER_FALLBACK_SCREENSHOT_DATA_URL =
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR4nGP4z8DwHwAFAAH/iZk9HQAAAABJRU5ErkJggg==";

    private static final ObjectMapper JSON = new ObjectMapper();

    private StreamReconciliation() {}

    /** A streamed function call that has not reported its result yet. */
    public record PendingStreamedFunctionCall(String callId, String name, String namespace,
                                              ModelItem.ToolCaller caller) {
        public PendingStreamedFunctionCall {
            if (callId == null || callId.isBlank()) {
                throw new IllegalArgumentException("A pending streamed call requires a call id");
            }
            name = name == null || name.isBlank() ? callId : name;
        }
    }

    /** A streamed shell or apply-patch call that has not reported its result yet. */
    public record PendingStreamedToolCall(String callId, ModelItem.ToolCaller caller) {
        public PendingStreamedToolCall {
            if (callId == null || callId.isBlank()) {
                throw new IllegalArgumentException("A pending streamed call requires a call id");
            }
        }
    }

    /** Mutable per-stream bookkeeping; mirrors {@code StreamAbortReconciliationState}. */
    public static final class StreamAbortReconciliationState {
        private String responseId;
        private final Map<String, PendingStreamedFunctionCall> pendingFunctionCalls = new LinkedHashMap<>();
        private final Map<String, PendingStreamedToolCall> pendingShellCalls = new LinkedHashMap<>();
        private final Map<String, PendingStreamedToolCall> pendingApplyPatchCalls = new LinkedHashMap<>();
        private final Map<String, String> pendingProgramCalls = new LinkedHashMap<>();

        /** The provider response id seen so far, if any. */
        public String responseId() {
            return responseId;
        }

        public Map<String, PendingStreamedFunctionCall> pendingFunctionCalls() {
            return java.util.Collections.unmodifiableMap(pendingFunctionCalls);
        }

        public Map<String, PendingStreamedToolCall> pendingShellCalls() {
            return java.util.Collections.unmodifiableMap(pendingShellCalls);
        }

        public Map<String, PendingStreamedToolCall> pendingApplyPatchCalls() {
            return java.util.Collections.unmodifiableMap(pendingApplyPatchCalls);
        }

        public Map<String, String> pendingProgramCalls() {
            return java.util.Collections.unmodifiableMap(pendingProgramCalls);
        }

        private void clear() {
            pendingFunctionCalls.clear();
            pendingShellCalls.clear();
            pendingApplyPatchCalls.clear();
            pendingProgramCalls.clear();
        }
    }

    /** Mirrors {@code createStreamAbortReconciliationState}. */
    public static StreamAbortReconciliationState createState() {
        return new StreamAbortReconciliationState();
    }

    /** Mirrors {@code buildFunctionAbortResult}. */
    public static ModelItem.FunctionCallResultItem buildFunctionAbortResult(
            PendingStreamedFunctionCall toolCall) {
        ObjectNode output = JSON.createObjectNode();
        output.put("type", "text");
        output.put("text", "aborted");
        return new ModelItem.FunctionCallResultItem(null, toolCall.name(), toolCall.namespace(),
                toolCall.callId(), ModelItem.STATUS_INCOMPLETE, toolCall.caller(), output, null);
    }

    /** Mirrors {@code buildComputerAbortResult}. */
    public static ModelItem.ComputerCallResultItem buildComputerAbortResult(String callId) {
        ObjectNode providerData = JSON.createObjectNode();
        providerData.put("status", ModelItem.STATUS_INCOMPLETE);
        return new ModelItem.ComputerCallResultItem(null, callId,
                new Content.ComputerToolOutput(COMPUTER_FALLBACK_SCREENSHOT_DATA_URL, null), providerData);
    }

    /** Mirrors {@code buildShellAbortResult}. */
    public static ModelItem.ShellCallResultItem buildShellAbortResult(PendingStreamedToolCall toolCall) {
        var content = new ModelItem.ShellCallOutputContent("", "aborted",
                ModelItem.ShellCallOutcome.Timeout.INSTANCE, null);
        return new ModelItem.ShellCallResultItem(null, toolCall.callId(), ModelItem.STATUS_INCOMPLETE,
                null, List.of(content), toolCall.caller(), null);
    }

    /** Mirrors {@code buildApplyPatchAbortResult}. */
    public static ModelItem.ApplyPatchCallResultItem buildApplyPatchAbortResult(
            PendingStreamedToolCall toolCall) {
        return new ModelItem.ApplyPatchCallResultItem(null, toolCall.callId(), ModelItem.STATUS_FAILED,
                "aborted", toolCall.caller(), null);
    }

    /**
     * Records a stream event. Mirrors {@code recordStreamEventForAbortReconciliation}: a completed
     * response clears every pending call, and raw provider events add or drop calls as their
     * output items open and close.
     */
    public static void recordStreamEvent(StreamAbortReconciliationState state, StreamEvent event) {
        if (event == null) return;
        if (event instanceof StreamEvent.ResponseCompleted done) {
            state.clear();
            state.responseId = done.response() == null ? null : done.response().id();
            return;
        }
        if (event.type() == null || !"model".equals(event.type())) return;
        if (!(event instanceof StreamEvent.GenericItem generic) || generic.event() == null) return;
        JsonNode rawEvent = JSON.valueToTree(generic.event());
        if (!rawEvent.isObject()) return;

        JsonNode rawType = rawEvent.get("type");
        String type = rawType != null && rawType.isTextual() ? rawType.textValue() : null;
        if ("response.created".equals(type)) {
            JsonNode response = rawEvent.get("response");
            if (response != null && response.isObject()) {
                JsonNode id = response.get("id");
                if (id != null && id.isTextual()) state.responseId = id.textValue();
            }
            return;
        }

        JsonNode item = rawEvent.get("item");
        if (item == null || !item.isObject()) return;
        String itemType = text(item, "type");
        String callId = text(item, "call_id");

        if ("response.output_item.added".equals(type)) {
            if ("program_output".equals(itemType) && callId != null && text(item, "id") != null) {
                state.pendingProgramCalls.put(callId, text(item, "id"));
            }
            return;
        }
        if (!"response.output_item.done".equals(type)) return;

        ModelItem.ToolCaller caller = toolCaller(item);
        if ("program".equals(itemType) && callId != null) {
            state.pendingProgramCalls.putIfAbsent(callId, generateProgramOutputId());
            return;
        }
        if ("program_output".equals(itemType) && callId != null) {
            state.pendingProgramCalls.remove(callId);
            return;
        }
        if ("function_call".equals(itemType) && callId != null) {
            state.pendingFunctionCalls.put(callId, new PendingStreamedFunctionCall(
                    callId, text(item, "name"), text(item, "namespace"), caller));
            return;
        }
        if ("shell_call".equals(itemType) && callId != null && isClientOwnedShellCall(item)) {
            state.pendingShellCalls.put(callId, new PendingStreamedToolCall(callId, caller));
            return;
        }
        if ("apply_patch_call".equals(itemType) && callId != null) {
            state.pendingApplyPatchCalls.put(callId, new PendingStreamedToolCall(callId, caller));
            return;
        }
        if ("function_call_output".equals(itemType) && callId != null) {
            state.pendingFunctionCalls.remove(callId);
            return;
        }
        if ("shell_call_output".equals(itemType) && callId != null) {
            state.pendingShellCalls.remove(callId);
            return;
        }
        if ("apply_patch_call_output".equals(itemType) && callId != null) {
            state.pendingApplyPatchCalls.remove(callId);
        }
    }

    /** Mirrors {@code buildAbortReconciliationInput}; order is functions, shells, patches, programs. */
    public static List<ModelItem> buildAbortReconciliationInput(StreamAbortReconciliationState state) {
        List<ModelItem> input = new ArrayList<>();
        for (var call : state.pendingFunctionCalls.values()) input.add(buildFunctionAbortResult(call));
        for (var call : state.pendingShellCalls.values()) input.add(buildShellAbortResult(call));
        for (var call : state.pendingApplyPatchCalls.values()) input.add(buildApplyPatchAbortResult(call));
        for (var entry : state.pendingProgramCalls.entrySet()) {
            input.add(new ModelItem.ProgramCallResultItem(entry.getValue(), entry.getKey(),
                    "aborted", ModelItem.STATUS_INCOMPLETE, null));
        }
        return List.copyOf(input);
    }

    /**
     * Mirrors {@code getAbortReconciliationPreviousResponseId}: a server conversation owns the
     * chain, so only the request's own id applies there; otherwise the streamed response id wins.
     */
    public static String getAbortReconciliationPreviousResponseId(
            StreamAbortReconciliationState state, String previousResponseId, String conversationId) {
        if (conversationId != null && !conversationId.isBlank()) return previousResponseId;
        return state.responseId == null ? previousResponseId : state.responseId;
    }

    /** Mirrors {@code shouldReconcileStreamAbort}. */
    public static boolean shouldReconcileStreamAbort(StreamAbortReconciliationState state) {
        return !state.pendingFunctionCalls.isEmpty()
                || !state.pendingProgramCalls.isEmpty()
                || !state.pendingShellCalls.isEmpty()
                || !state.pendingApplyPatchCalls.isEmpty();
    }

    /** Mirrors {@code markAbortReconciliationComplete}. */
    public static void markAbortReconciliationComplete(StreamAbortReconciliationState state,
                                                       Model.Response response) {
        state.clear();
        if (response != null && response.responseId() != null && !response.responseId().isBlank()) {
            state.responseId = response.responseId();
        }
    }

    private static ModelItem.ToolCaller toolCaller(JsonNode item) {
        JsonNode caller = item.get("caller");
        if (caller == null || !caller.isObject()) return null;
        String type = text(caller, "type");
        if ("direct".equals(type)) return ModelItem.ToolCaller.Direct.INSTANCE;
        if ("program".equals(type)) {
            String callerId = text(caller, "caller_id");
            if (callerId != null) return new ModelItem.ToolCaller.Program(callerId);
        }
        return null;
    }

    private static boolean isClientOwnedShellCall(JsonNode item) {
        JsonNode environment = item.get("environment");
        if (environment == null || !environment.isObject()) return true;
        return "local".equals(text(environment, "type"));
    }

    private static String text(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private static String generateProgramOutputId() {
        return "prog_out_" + UUID.randomUUID().toString().replace("-", "");
    }
}
