package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.agenticbox.Model;
import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The item-shaping half of {@code runner/items.ts}: {@code trimToLatestCompaction} and the full
 * {@code dropOrphanToolCalls}, including the programmatic-call and hosted-call ownership rules the
 * legacy item vocabulary could not express before {@link ItemBridge} existed.
 *
 * <p>The reference operates on protocol items. Here they are {@link JsonNode}, which is what the
 * correlation layer reads, and the legacy {@link Model.Item} entry point converts through
 * {@link ItemBridge#protocolJson(Model.Item)}. Pruning is decided as a set of dropped indexes, so
 * the same decision applies to whichever carrier the caller holds.</p>
 */
public final class AgentInputItems {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String REASONING = "reasoning";
    private static final String PROGRAM = "program";
    private static final String PROGRAM_OUTPUT = "program_output";
    private static final String HOSTED_TOOL_CALL = "hosted_tool_call";
    private static final String SHELL_CALL = "shell_call";
    private static final String SHELL_CALL_OUTPUT = "shell_call_output";
    private static final String COMPACTION = "compaction";

    private AgentInputItems() {
    }

    /**
     * Whether reasoning item ids are kept when generated items are turned into model input. Mirrors
     * {@code ReasoningItemIdPolicy}.
     */
    public enum ReasoningItemIdPolicy {
        PRESERVE("preserve"),
        OMIT("omit");

        private final String wire;

        ReasoningItemIdPolicy(String wire) {
            this.wire = wire;
        }

        public String wireValue() {
            return wire;
        }

        /** Reads the persisted form, or {@code null} for anything unrecognised (the reference default). */
        public static ReasoningItemIdPolicy fromWire(String value) {
            for (ReasoningItemIdPolicy policy : values()) {
                if (policy.wire.equals(value)) return policy;
            }
            return null;
        }
    }

    /**
     * Normalises caller input into the shape the model expects. Mirrors {@code toAgentInputList}: a
     * plain string becomes one user message, and a list is copied.
     */
    public static List<Model.Item> toAgentInputList(String originalInput) {
        return originalInput == null
                ? List.of()
                : List.of(Model.Item.user(originalInput));
    }

    /** Mirrors {@code toAgentInputList} for an already-built item list. */
    public static List<Model.Item> toAgentInputList(List<Model.Item> originalInput) {
        return originalInput == null ? List.of() : List.copyOf(originalInput);
    }

    /**
     * Extracts model-ready output items from run items, skipping approval placeholders. Mirrors
     * {@code extractOutputItemsFromRunItems}: output-only metadata is stripped, a JSON {@code null}
     * status is removed so a provider default applies, and reasoning ids go when the policy says so.
     */
    public static List<JsonNode> extractOutputItemsFromRunItems(
            List<JsonNode> items, ReasoningItemIdPolicy reasoningItemIdPolicy) {
        if (items == null) return List.of();
        var extracted = new ArrayList<JsonNode>(items.size());
        for (JsonNode item : items) {
            if (isObject(item) && "tool_approval_item".equals(typeOf(item))) continue;
            JsonNode normalized = withoutNullStatus(stripOutputOnlyCreatedBy(item));
            extracted.add(stripReasoningItemIdForPolicy(normalized, reasoningItemIdPolicy));
        }
        return List.copyOf(extracted);
    }

    /**
     * Removes the {@code created_by} bookkeeping the providers attach to their own output. Mirrors
     * {@code stripOutputOnlyCreatedBy}, including the per-chunk markers on shell output.
     */
    public static JsonNode stripOutputOnlyCreatedBy(JsonNode item) {
        if (!isObject(item)) return item;
        boolean topLevel = item.has("created_by");
        boolean shellChunks = false;
        JsonNode output = item.get("output");
        if (SHELL_CALL_OUTPUT.equals(typeOf(item)) && output != null && output.isArray()) {
            for (JsonNode entry : output) {
                if (isObject(entry) && entry.has("created_by")) {
                    shellChunks = true;
                    break;
                }
            }
        }
        if (!topLevel && !shellChunks) return item;
        var normalized = ((com.fasterxml.jackson.databind.node.ObjectNode) item.deepCopy());
        normalized.remove("created_by");
        if (shellChunks) {
            var chunks = MAPPER.createArrayNode();
            for (JsonNode entry : output) {
                if (isObject(entry) && entry.has("created_by")) {
                    var copy = (com.fasterxml.jackson.databind.node.ObjectNode) entry.deepCopy();
                    copy.remove("created_by");
                    chunks.add(copy);
                } else {
                    chunks.add(entry);
                }
            }
            normalized.set("output", chunks);
        }
        return normalized;
    }

    /**
     * Drops a {@code null} status so the provider applies its own default. Mirrors
     * {@code withoutNullStatus}: the field is removed, not set to a value the schema rejects.
     */
    public static JsonNode withoutNullStatus(JsonNode item) {
        if (!isObject(item) || !item.has("status") || !item.get("status").isNull()) return item;
        var copy = (com.fasterxml.jackson.databind.node.ObjectNode) item.deepCopy();
        copy.remove("status");
        return copy;
    }

    /**
     * Removes a reasoning item's id when the policy is {@link ReasoningItemIdPolicy#OMIT}. Mirrors
     * {@code stripReasoningItemIdForPolicy}: everything else is returned untouched.
     */
    public static JsonNode stripReasoningItemIdForPolicy(
            JsonNode item, ReasoningItemIdPolicy reasoningItemIdPolicy) {
        if (reasoningItemIdPolicy != ReasoningItemIdPolicy.OMIT) return item;
        if (!isObject(item) || !REASONING.equals(typeOf(item)) || !item.has("id")) return item;
        var copy = (com.fasterxml.jackson.databind.node.ObjectNode) item.deepCopy();
        copy.remove("id");
        return copy;
    }

    /**
     * The generated items that continue into the next request: trimmed at the last compaction, then
     * stripped of orphan calls. Mirrors the private {@code getContinuationOutputItems}.
     */
    public static List<JsonNode> getContinuationOutputItems(
            List<JsonNode> generatedItems, ReasoningItemIdPolicy reasoningItemIdPolicy) {
        var generated = trimToLatestCompaction(
                extractOutputItemsFromRunItems(generatedItems, reasoningItemIdPolicy));
        return dropOrphanToolCalls(generated, null);
    }

    /**
     * The model input for the current turn: caller input plus the continuation output, trimmed at
     * the last compaction. Mirrors {@code prepareModelInputItems}.
     */
    public static List<JsonNode> prepareModelInputItems(
            List<JsonNode> callerItems, List<JsonNode> generatedItems,
            ReasoningItemIdPolicy reasoningItemIdPolicy) {
        var combined = new ArrayList<JsonNode>();
        if (callerItems != null) combined.addAll(callerItems);
        combined.addAll(getContinuationOutputItems(generatedItems, reasoningItemIdPolicy));
        return trimToLatestCompaction(combined);
    }

    /**
     * The model input for the current turn of a run in flight: the caller's input items plus the
     * continuation output. Mirrors {@code getTurnInput}.
     */
    public static List<JsonNode> getTurnInput(
            List<JsonNode> inputItems, List<JsonNode> generatedItems,
            ReasoningItemIdPolicy reasoningItemIdPolicy) {
        var combined = new ArrayList<JsonNode>();
        if (inputItems != null) combined.addAll(inputItems);
        combined.addAll(getContinuationOutputItems(generatedItems, reasoningItemIdPolicy));
        return trimToLatestCompaction(combined);
    }

    /**
     * The run's output items: the continuation output of everything except items admitted while
     * resuming. Mirrors {@code getRunOutput}.
     */
    public static List<JsonNode> getRunOutput(
            List<JsonNode> generatedItems, ReasoningItemIdPolicy reasoningItemIdPolicy) {
        if (generatedItems == null) return List.of();
        var withoutInput = new ArrayList<JsonNode>(generatedItems.size());
        for (JsonNode item : generatedItems) {
            if (isObject(item) && "input_item".equals(typeOf(item))) continue;
            withoutInput.add(item);
        }
        return getContinuationOutputItems(withoutInput, reasoningItemIdPolicy);
    }

    /**
     * Mirrors {@link #getRunOutput} for the legacy item carrier, which is what the runner accumulates.
     *
     * <p>Each row is read as protocol JSON, shaped, then decoded back through {@link ItemBridge}. A
     * shape that does not decode (a legacy row that is not a protocol record at all) is passed
     * through unchanged rather than silently dropped.</p>
     */
    public static List<Model.Item> outputItems(
            List<Model.Item> generatedItems, ReasoningItemIdPolicy reasoningItemIdPolicy) {
        if (generatedItems == null || generatedItems.isEmpty()) return List.of();
        var protocol = new ArrayList<JsonNode>(generatedItems.size());
        for (Model.Item item : generatedItems) {
            protocol.add(item == null ? null : ItemBridge.protocolJson(item));
        }
        // Keep the row identities alongside the protocol view, because shaping rebuilds every node.
        var kept = new ArrayList<Integer>(protocol.size());
        for (int index = 0; index < protocol.size(); index++) {
            JsonNode node = protocol.get(index);
            if (isObject(node) && "input_item".equals(typeOf(node))) continue;
            kept.add(index);
        }
        int boundary = 0;
        for (int position = 0; position < kept.size(); position++) {
            if (isCompactionNode(protocol.get(kept.get(position)))) boundary = position;
        }
        kept = new ArrayList<>(kept.subList(boundary, kept.size()));
        var keptNodes = new ArrayList<JsonNode>(kept.size());
        for (int index : kept) keptNodes.add(protocol.get(index));
        var dropped = droppedIndexes(keptNodes, null);
        var output = new ArrayList<Model.Item>(kept.size() - dropped.size());
        for (int position = 0; position < kept.size(); position++) {
            if (dropped.contains(position)) continue;
            int source = kept.get(position);
            JsonNode shaped = stripReasoningItemIdForPolicy(
                    withoutNullStatus(stripOutputOnlyCreatedBy(keptNodes.get(position))),
                    reasoningItemIdPolicy);
            output.add(decodeOrKeep(shaped, generatedItems.get(source)));
        }
        return List.copyOf(output);
    }

    private static Model.Item decodeOrKeep(JsonNode node, Model.Item original) {
        try {
            return ItemBridge.toLegacy(ModelItem.decode(node));
        } catch (RuntimeException failure) {
            return original;
        }
    }

    /**
     * Reports whether the value is a compaction item, whichever carrier it arrived in. Mirrors the
     * {@code rawItem?.type === 'compaction'} test in {@code trimToLatestCompaction}: the reference
     * accepts both an {@code AgentInputItem} and a {@code RunItem} wrapper, so a typed
     * {@link ModelItem.CompactionItem} counts as well.
     */
    public static boolean isCompactionItem(Object item) {
        if (item instanceof ModelItem.CompactionItem) {
            return true;
        }
        if (item instanceof Model.Item legacy) {
            return legacy.kind() == Model.Kind.OTHER && isCompactionNode(legacy.data());
        }
        if (item instanceof JsonNode node) {
            return isCompactionNode(node);
        }
        return false;
    }

    /**
     * Keeps everything from the last compaction item onwards. Mirrors
     * {@code trimToLatestCompaction}: the compaction item itself stays, and a payload without one is
     * returned unchanged.
     */
    public static <T> List<T> trimToLatestCompaction(List<T> items) {
        if (items == null || items.isEmpty()) {
            return items;
        }
        for (int index = items.size() - 1; index >= 0; index--) {
            if (isCompactionItem(items.get(index))) {
                return List.copyOf(items.subList(index, items.size()));
            }
        }
        return items;
    }

    /**
     * Drops tool calls no result answers and results no call owns, over the rows named by
     * {@code pruningIndexes} (every row when {@code null}). Mirrors {@code dropOrphanToolCalls}.
     *
     * <p>Rows outside the pruning set are still read for correlation — a call survives when any
     * result in the whole payload answers it — but they are never dropped themselves, except for
     * program-owned rows, which the reference filters before that check.</p>
     */
    public static List<JsonNode> dropOrphanToolCalls(List<JsonNode> items, Set<Integer> pruningIndexes) {
        if (items == null || items.isEmpty()) {
            return items == null ? List.of() : items;
        }
        Set<Integer> excluded = droppedIndexes(items, pruningIndexes);
        if (excluded.isEmpty()) {
            return List.copyOf(items);
        }
        var kept = new ArrayList<JsonNode>(items.size() - excluded.size());
        for (int index = 0; index < items.size(); index++) {
            if (!excluded.contains(index)) kept.add(items.get(index));
        }
        return List.copyOf(kept);
    }

    /**
     * The set of row indexes {@link #dropOrphanToolCalls} removes: dropped calls and results plus the
     * reasoning items that directly precede a dropped row. Package-visible so the legacy entry point
     * can reuse the identical decision.
     */
    static Set<Integer> droppedIndexes(List<JsonNode> items, Set<Integer> pruningIndexes) {
        Map<String, Set<String>> completedByResultType = collectCompletedCallIdsByResultType(items);
        Set<String> programCallIds = collectProgramCallIds(items);
        Set<String> programOwnedCallKeys = collectProgramOwnedCallKeys(items);
        Set<Integer> dropped = new LinkedHashSet<>();
        Set<String> activeProgramCallIds = new LinkedHashSet<>();
        Set<String> orphanProgramCallIds = new LinkedHashSet<>();

        for (int index = 0; index < items.size(); index++) {
            if (pruningIndexes != null && !pruningIndexes.contains(index)) continue;
            JsonNode item = items.get(index);
            if (!isObject(item) || !PROGRAM.equals(typeOf(item))) continue;
            String callId = text(item, "callId");
            if (callId == null) continue;
            if (completedByResultType.getOrDefault(PROGRAM_OUTPUT, Set.of()).contains(callId)) continue;
            if (hasRetainedProgramOwnedItem(items, callId, pruningIndexes)) {
                activeProgramCallIds.add(callId);
            } else {
                orphanProgramCallIds.add(callId);
            }
        }

        for (int index = 0; index < items.size(); index++) {
            JsonNode item = items.get(index);
            if (!isObject(item)) continue;
            String programCallerId = getProgramCallerId(item);
            if (programCallerId != null) {
                if (!programCallIds.contains(programCallerId)
                        || orphanProgramCallIds.contains(programCallerId)) {
                    dropped.add(index);
                    continue;
                }
                var correlation = ToolResultCorrelation.getToolResultCorrelationForResult(item);
                String resultKey = correlation == null ? null
                        : getProgramOwnedCorrelationKey(programCallerId, correlation);
                if (resultKey != null && !programOwnedCallKeys.contains(resultKey)) {
                    dropped.add(index);
                    continue;
                }
            }
            if (pruningIndexes != null && !pruningIndexes.contains(index)) continue;
            String type = typeOf(item);
            String callId = text(item, "callId");
            if (type == null || callId == null) continue;
            if (PROGRAM_OUTPUT.equals(type) && !programCallIds.contains(callId)) {
                dropped.add(index);
                continue;
            }
            String resultType = ToolResultCorrelation.getSimpleToolResultTypeForCall(type);
            if (resultType == null) continue;
            if (isPendingHostedShellCall(item)) continue;
            if (PROGRAM.equals(type) && activeProgramCallIds.contains(callId)) continue;
            if (completedByResultType.getOrDefault(resultType, Set.of()).contains(callId)) continue;
            dropped.add(index);
        }

        if (dropped.isEmpty()) {
            return dropped;
        }
        return withReasoningPrecedingDroppedCalls(items, dropped, pruningIndexes);
    }

    /** Adds the reasoning rows that lead straight into a dropped row. */
    private static Set<Integer> withReasoningPrecedingDroppedCalls(
            List<JsonNode> items, Set<Integer> droppedIndexes, Set<Integer> pruningIndexes) {
        Set<Integer> dropReasoning = new LinkedHashSet<>();
        for (int index = items.size() - 1; index >= 0; index--) {
            if (pruningIndexes != null && !pruningIndexes.contains(index)) continue;
            JsonNode item = items.get(index);
            if (!isObject(item) || !REASONING.equals(typeOf(item)) || droppedIndexes.contains(index)) {
                continue;
            }
            for (int next = index + 1; next < items.size(); next++) {
                if (dropReasoning.contains(next)) continue;
                JsonNode nextItem = items.get(next);
                if (isObject(nextItem) && REASONING.equals(typeOf(nextItem))) continue;
                if (droppedIndexes.contains(next)) dropReasoning.add(index);
                break;
            }
        }
        if (dropReasoning.isEmpty()) {
            return droppedIndexes;
        }
        Set<Integer> excluded = new LinkedHashSet<>(droppedIndexes);
        excluded.addAll(dropReasoning);
        return excluded;
    }

    /** The call ids each simple result type answers. Mirrors {@code collectCompletedCallIdsByResultType}. */
    private static Map<String, Set<String>> collectCompletedCallIdsByResultType(List<JsonNode> items) {
        Map<String, Set<String>> completed = new LinkedHashMap<>();
        for (JsonNode item : items) {
            if (!isObject(item)) continue;
            String type = typeOf(item);
            String callId = text(item, "callId");
            if (type == null || callId == null) continue;
            if (!ToolResultCorrelation.isSimpleToolResultType(type)) continue;
            completed.computeIfAbsent(type, key -> new LinkedHashSet<>()).add(callId);
        }
        return completed;
    }

    /** Mirrors {@code collectProgramCallIds}. */
    private static Set<String> collectProgramCallIds(List<JsonNode> items) {
        Set<String> callIds = new LinkedHashSet<>();
        for (JsonNode item : items) {
            if (!isObject(item) || !PROGRAM.equals(typeOf(item))) continue;
            String callId = text(item, "callId");
            if (callId != null) callIds.add(callId);
        }
        return callIds;
    }

    /**
     * Whether a programmatic call still owns a live item. Mirrors
     * {@code hasRetainedProgramOwnedItem}: a pending hosted shell call, or a hosted call with no
     * result, keeps the program alive on its own; otherwise the program survives only when one of its
     * calls and one of its results are still paired.
     */
    private static boolean hasRetainedProgramOwnedItem(
            List<JsonNode> items, String programCallId, Set<Integer> pruningIndexes) {
        Set<String> retainedCallKeys = new LinkedHashSet<>();
        Set<String> retainedResultKeys = new LinkedHashSet<>();
        for (int index = 0; index < items.size(); index++) {
            JsonNode item = items.get(index);
            if (!isObject(item) || !programCallId.equals(getProgramCallerId(item))) continue;
            var result = ToolResultCorrelation.getToolResultCorrelationForResult(item);
            boolean pruned = pruningIndexes != null && pruningIndexes.contains(index);
            if (!pruned && (isPendingHostedShellCall(item)
                    || (HOSTED_TOOL_CALL.equals(typeOf(item)) && result == null))) {
                return true;
            }
            var call = ToolResultCorrelation.getToolResultCorrelationForCall(item);
            if (call != null) retainedCallKeys.add(ToolResultCorrelation.getToolResultCorrelationKey(call));
            if (result != null) retainedResultKeys.add(ToolResultCorrelation.getToolResultCorrelationKey(result));
        }
        for (String key : retainedCallKeys) {
            if (retainedResultKeys.contains(key)) return true;
        }
        return false;
    }

    /** Mirrors {@code getProgramCallerId}: {@code caller: {type: 'program', callerId}} only. */
    private static String getProgramCallerId(JsonNode item) {
        if (!isObject(item) || !item.has("caller")) return null;
        JsonNode caller = item.get("caller");
        if (caller == null || !caller.isObject()) return null;
        if (!PROGRAM.equals(typeOf(caller))) return null;
        return text(caller, "callerId");
    }

    /** Mirrors {@code getProgramOwnedCorrelationKey}: {@code JSON.stringify([callId, key])}. */
    private static String getProgramOwnedCorrelationKey(
            String programCallId, ToolResultCorrelation.Correlation correlation) {
        ArrayNode key = MAPPER.createArrayNode();
        key.add(programCallId);
        key.add(ToolResultCorrelation.getToolResultCorrelationKey(correlation));
        return key.toString();
    }

    /** Mirrors {@code collectProgramOwnedCallKeys}. */
    private static Set<String> collectProgramOwnedCallKeys(List<JsonNode> items) {
        Set<String> callKeys = new LinkedHashSet<>();
        for (JsonNode item : items) {
            String programCallId = getProgramCallerId(item);
            if (programCallId == null) continue;
            var correlation = ToolResultCorrelation.getToolResultCorrelationForCall(item);
            if (correlation == null) continue;
            callKeys.add(getProgramOwnedCorrelationKey(programCallId, correlation));
        }
        return callKeys;
    }

    /** Mirrors {@code isPendingHostedShellCall}: absent or {@code in_progress}. */
    private static boolean isPendingHostedShellCall(JsonNode item) {
        if (!isObject(item) || !SHELL_CALL.equals(typeOf(item))) return false;
        String status = text(item, "status");
        return status == null || "in_progress".equals(status);
    }

    private static boolean isCompactionNode(JsonNode node) {
        return isObject(node) && COMPACTION.equals(typeOf(node));
    }

    private static boolean isObject(JsonNode node) {
        return node != null && node.isObject();
    }

    private static String typeOf(JsonNode node) {
        return text(node, "type");
    }

    private static String text(JsonNode node, String field) {
        if (!isObject(node)) return null;
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.textValue() : null;
    }
}
