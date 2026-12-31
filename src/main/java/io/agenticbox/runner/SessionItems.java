package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.sandbox.shared.StableJson;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;

/**
 * Session row reconciliation. Mirrors {@code runner/sessionItems.ts}.
 *
 * <p>The TypeScript module works on {@code AgentInputItem} (protocol JSON) and on {@code Session}
 * objects. On the JVM the protocol carrier is {@link JsonNode}, so items are handled as JSON and
 * the session-specific normalisation is supplied as a {@link Function} hook instead of a
 * {@code Session} instance — the same seam {@code comparable(...)} closes inside TypeScript.</p>
 *
 * <p>Ported here: {@code recordRetainedWindow}, {@code getRetainedUserMessages},
 * {@code getModelVisibleSessionItems}, {@code hasCompleteApprovalGroups},
 * {@code normalizeItemsForSessionPersistence} (transient call-id stripping plus
 * deduplication), {@code storedToolOutputMatches} (with the structured tool output projector in
 * {@link ToolOutputNormalization}) and the array comparison helpers.</p>
 *
 * <p>The TypeScript {@code sanitizeValueForSession} rewrites {@code Uint8Array} payloads into
 * {@code data:} URLs. On the JVM the carrier is already JSON, where binary content has been encoded
 * before it reaches this layer, so the equivalent step is the identity. That is documented rather
 * than simulated.</p>
 */
public final class SessionItems {

    /** A retained compaction window: the expected prefix and the total item count it came from. */
    public record RetainedWindow(List<JsonNode> prefix, int length) {
        public RetainedWindow {
            prefix = List.copyOf(prefix);
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private static final Map<Object, RetainedWindow> RETAINED_WINDOWS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /**
     * Drops tool calls that no result answers and results that no call owns, over the rows named by
     * {@code pruningIndexes} (every row when {@code null}). Mirrors {@code dropOrphanToolCalls}.
     *
     * <p>The decision itself lives in {@link AgentInputItems#dropOrphanToolCalls}, which works on
     * protocol JSON and therefore also covers the program, hosted-shell and tool-search families. A
     * legacy item is read through {@link ItemBridge#protocolJson(Model.Item)}, so a caller holding
     * {@link io.agenticbox.Model.Item} rows gets exactly the same set of dropped rows.</p>
     *
     * <p>Both directions look at the whole list, exactly as the reference does: a call survives when
     * any result in the payload answers it, even one that is itself pruned from the request.</p>
     */
    public static List<io.agenticbox.Model.Item> dropOrphanToolCalls(
            List<io.agenticbox.Model.Item> items, Set<Integer> pruningIndexes) {
        if (items == null || items.isEmpty()) {
            return items == null ? List.of() : items;
        }
        var protocol = new ArrayList<JsonNode>(items.size());
        for (var item : items) {
            protocol.add(item == null ? null : ItemBridge.protocolJson(item));
        }
        var dropped = AgentInputItems.droppedIndexes(protocol, pruningIndexes);
        if (dropped.isEmpty()) {
            return List.copyOf(items);
        }
        var kept = new ArrayList<io.agenticbox.Model.Item>(items.size() - dropped.size());
        for (int index = 0; index < items.size(); index++) {
            if (!dropped.contains(index)) kept.add(items.get(index));
        }
        return List.copyOf(kept);
    }

    private SessionItems() {
    }

    /**
     * Remembers the retained window on a read result, but only when the read really starts with
     * that prefix. Mirrors {@code recordRetainedWindow}.
     */
    public static void recordRetainedWindow(
            Object read, List<JsonNode> items, RetainedWindow window) {
        if (read == null || window == null) {
            return;
        }
        if (matchingPrefix(items, window) != null) {
            RETAINED_WINDOWS.put(read, window);
        }
    }

    /** The retained window remembered for a read result, or {@code null}. */
    public static RetainedWindow retainedWindow(Object read) {
        return read != null ? RETAINED_WINDOWS.get(read) : null;
    }

    /**
     * Returns the user-visible compaction prefix when the read still carries it. Mirrors
     * {@code getRetainedUserMessages}.
     *
     * @param read          the read result that {@link #recordRetainedWindow} saw
     * @param items         the items the wrapper returned
     * @param history       the stored history the runner received
     * @param preparedInput the model input the runner prepared
     */
    public static List<JsonNode> getRetainedUserMessages(
            Object read,
            List<JsonNode> items,
            List<JsonNode> history,
            List<JsonNode> preparedInput) {
        RetainedWindow window = retainedWindow(read);
        if (window == null) {
            return null;
        }
        if (items.size() - history.size() != window.prefix().size() - 1) {
            return null;
        }
        if (preparedInput.isEmpty() || history.isEmpty()
                || preparedInput.get(0) != history.get(0)) {
            return null;
        }
        for (JsonNode item : preparedInput.subList(1, preparedInput.size())) {
            if ("compaction".equals(typeOf(item))) {
                return null;
            }
        }
        List<JsonNode> prefix = matchingPrefix(items, window);
        return prefix != null ? prefix.subList(0, prefix.size() - 1) : null;
    }

    /**
     * Returns the model-visible representation of every stored item, but only when each stored
     * occurrence is covered in order. Mirrors {@code getModelVisibleSessionItems}.
     *
     * @param comparable          session normalisation hook ({@code comparable} in TypeScript)
     * @param omitReasoningItemIds whether reasoning item IDs are dropped for replay
     * @param stored              the stored history rows
     * @param exchangeItems       the items the compaction exchange reported
     * @return the visible items, or {@code null} when the coverage check fails
     */
    public static List<JsonNode> getModelVisibleSessionItems(
            Function<List<JsonNode>, List<JsonNode>> comparable,
            boolean omitReasoningItemIds,
            List<JsonNode> stored,
            List<JsonNode> exchangeItems) {
        List<JsonNode> history = normalizeEach(comparable, stored);
        List<JsonNode> modelItems = normalizeEach(comparable, exchangeItems);
        if (history.size() != stored.size() || modelItems.size() != exchangeItems.size()) {
            return null;
        }
        List<JsonNode> visible = new ArrayList<>();
        int cursor = 0;
        for (JsonNode item : history) {
            JsonNode replayItem = stripReasoningItemIdForPolicy(item, omitReasoningItemIds);
            while (cursor < modelItems.size()
                    && !singleMatch(item, modelItems.get(cursor))
                    && !singleMatch(replayItem, modelItems.get(cursor))
                    && !singleMatch(item,
                            stripReasoningItemIdForPolicy(modelItems.get(cursor), omitReasoningItemIds))) {
                cursor++;
            }
            if (cursor == modelItems.size()) {
                return null;
            }
            visible.add(exchangeItems.get(cursor));
            cursor++;
        }
        return visible;
    }

    /**
     * Checks that every tool result in the covered history has its call (and every call its result)
     * before an approval group is compacted automatically. Mirrors {@code hasCompleteApprovalGroups}.
     *
     * @param items                the items to check
     * @param compactionApprovalId per-index compaction identity for the local tool families that
     *                             own a separate approval pause; may be {@code null}
     */
    public static boolean hasCompleteApprovalGroups(
            List<JsonNode> items, IntFunction<String> compactionApprovalId) {
        Map<String, Integer> pending = new java.util.LinkedHashMap<>();
        for (int index = 0; index < items.size(); index++) {
            JsonNode item = items.get(index);
            ToolResultCorrelation.Correlation call =
                    ToolResultCorrelation.getToolResultCorrelationForCall(item);
            ToolResultCorrelation.Correlation correlation = call != null
                    ? call
                    : ToolResultCorrelation.getToolResultCorrelationForResult(item);
            if (correlation == null) {
                continue;
            }
            String key = ToolResultCorrelation.getToolResultCorrelationKey(correlation);
            switch (correlation.resultType()) {
                case ToolResultCorrelation.FUNCTION_CALL_RESULT,
                     ToolResultCorrelation.HOSTED_MCP_APPROVAL_RESPONSE -> {
                    // Paired by call ID alone.
                }
                case ToolResultCorrelation.COMPUTER_CALL_RESULT,
                     ToolResultCorrelation.APPLY_PATCH_CALL_OUTPUT,
                     ToolResultCorrelation.SHELL_CALL_OUTPUT -> {
                    String approvalId = compactionApprovalId != null
                            ? compactionApprovalId.apply(index)
                            : null;
                    if (approvalId == null
                            && ToolResultCorrelation.SHELL_CALL_OUTPUT.equals(
                                    correlation.resultType())) {
                        continue;
                    }
                    if (approvalId != null) {
                        key = StableJson.stringify(List.of(key, approvalId));
                    }
                }
                default -> {
                    continue;
                }
            }

            int count = pending.getOrDefault(key, 0);
            if (call != null) {
                pending.put(key, count + 1);
            } else if (count == 0) {
                return false;
            } else if (count == 1) {
                pending.remove(key);
            } else {
                pending.put(key, count - 1);
            }
        }
        return pending.isEmpty();
    }

    /** Mirrors {@code hasCompleteApprovalGroups(items)} without a compaction identity resolver. */
    public static boolean hasCompleteApprovalGroups(List<JsonNode> items) {
        return hasCompleteApprovalGroups(items, null);
    }

    /**
     * Normalises items before they are written to a session store. Mirrors
     * {@code normalizeItemsForSessionPersistence}: strip ids that are provider-transient, sanitise
     * binary payloads (identity for JSON carriers, see the class note), then deduplicate.
     */
    public static List<JsonNode> normalizeItemsForSessionPersistence(List<JsonNode> items) {
        List<JsonNode> sanitized = new ArrayList<>(items.size());
        for (JsonNode item : items) {
            sanitized.add(sanitizeValueForSession(stripTransientCallIds(item)));
        }
        return deduplicateAgentInputItemsPreferringLatest(sanitized);
    }

    /**
     * Mirrors {@code stripTransientCallIds}: drops {@code id} from items whose identity is the
     * provider call id rather than the item id. Recurses into arrays and nested objects.
     */
    public static JsonNode stripTransientCallIds(JsonNode value) {
        if (value == null || value.isNull() || value.isValueNode()) {
            return value;
        }
        if (value.isArray()) {
            com.fasterxml.jackson.databind.node.ArrayNode copy =
                    com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            value.forEach(entry -> copy.add(stripTransientCallIds(entry)));
            return copy;
        }
        if (!value.isObject()) {
            return value;
        }
        String type = typeOf(value);
        boolean protocolItem = type != null && !type.isEmpty();
        boolean stripId = protocolItem && shouldStripIdForProtocolItem(value, type);
        ObjectNode copy = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        value.fields().forEachRemaining(field -> {
            if (stripId && "id".equals(field.getKey())) {
                return;
            }
            copy.set(field.getKey(), stripTransientCallIds(field.getValue()));
        });
        return copy;
    }

    /** Mirrors {@code sanitizeValueForSession}; the JSON carrier has already encoded binary data. */
    public static JsonNode sanitizeValueForSession(JsonNode value) {
        return value;
    }

    /**
     * Mirrors {@code deduplicateAgentInputItemsPreferringLatest}: provider-identified items collapse
     * to one row. Causal precursors (calls, reasoning, compaction, approval requests) keep their
     * earliest position so they cannot move behind a required follower; other identified items keep
     * their earliest anchor as well, with the latest payload substituted.
     */
    public static List<JsonNode> deduplicateAgentInputItemsPreferringLatest(List<JsonNode> items) {
        Map<String, JsonNode> latestByKey = new java.util.LinkedHashMap<>();
        Map<String, Integer> anchorIndexByKey = new java.util.LinkedHashMap<>();
        for (int index = 0; index < items.size(); index++) {
            JsonNode item = items.get(index);
            String key = deduplicationKey(item);
            if (key == null) {
                continue;
            }
            latestByKey.put(key, item);
            if (!anchorIndexByKey.containsKey(key) || !isCausalPrecursorItem(item)) {
                anchorIndexByKey.put(key, index);
            }
        }
        List<JsonNode> deduplicated = new ArrayList<>(items.size());
        for (int index = 0; index < items.size(); index++) {
            JsonNode item = items.get(index);
            String key = deduplicationKey(item);
            if (key == null) {
                deduplicated.add(item);
            } else if (anchorIndexByKey.get(key) == index) {
                deduplicated.add(latestByKey.get(key));
            }
        }
        return deduplicated;
    }

    /** Mirrors {@code getAgentInputItemDeduplicationKey}. */
    static String deduplicationKey(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        String type = typeOf(item);
        JsonNode role = item.get("role");
        if ((role != null && role.isTextual()) || "message".equals(type)) {
            return null;
        }
        if (type == null || type.isEmpty()) {
            return null;
        }
        ToolResultCorrelation.Correlation call =
                ToolResultCorrelation.getToolResultCorrelationForCall(item);
        if (call != null && call.id() != null && !call.id().isEmpty()) {
            return key("call", type, ToolResultCorrelation.getToolResultCorrelationKey(call));
        }
        ToolResultCorrelation.Correlation result =
                ToolResultCorrelation.getToolResultCorrelationForResult(item);
        if (result != null && result.id() != null && !result.id().isEmpty()) {
            return key("result", type, ToolResultCorrelation.getToolResultCorrelationKey(result));
        }
        JsonNode id = item.get("id");
        if (id != null && id.isTextual() && !id.textValue().isEmpty()) {
            return key("item", type, id.textValue());
        }
        return null;
    }

    /** Mirrors {@code isCausalPrecursorItem}. */
    static boolean isCausalPrecursorItem(JsonNode item) {
        if (item == null || !item.isObject()) {
            return false;
        }
        String type = typeOf(item);
        if ("tool_search_call".equals(type)) {
            return true;
        }
        if ("hosted_tool_call".equals(type)
                && ToolResultCorrelation.getToolResultCorrelationForResult(item) == null) {
            return true;
        }
        if ("compaction".equals(type) || "reasoning".equals(type)) {
            return true;
        }
        return ToolResultCorrelation.getToolResultCorrelationForCall(item) != null;
    }

    private static String key(String kind, String type, String identity) {
        return new com.fasterxml.jackson.databind.node.ArrayNode(
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance)
                .add(kind).add(type).add(identity).toString();
    }

    private static boolean shouldStripIdForProtocolItem(JsonNode record, String type) {
        switch (type) {
            case "function_call", "function_call_result":
                return true;
            case "tool_search_call", "tool_search_output":
                return hasToolSearchCallId(record);
            default:
                return false;
        }
    }

    private static boolean hasToolSearchCallId(JsonNode record) {
        String topLevel = firstText(record, "call_id", "callId");
        if (topLevel != null && !topLevel.isEmpty()) {
            return true;
        }
        JsonNode providerData = record.get("providerData");
        if (providerData == null || !providerData.isObject()) {
            return false;
        }
        String provider = firstText(providerData, "call_id", "callId");
        return provider != null && !provider.isEmpty();
    }

    private static String firstText(JsonNode node, String first, String second) {
        for (String field : List.of(first, second)) {
            JsonNode value = node.get(field);
            if (value != null && value.isTextual()) {
                return value.textValue();
            }
        }
        return null;
    }

    /** Mirrors {@code sessionItemArraysMatch}. */
    public static boolean sessionItemArraysMatch(List<JsonNode> items, List<JsonNode> expected) {
        return items.size() == expected.size() && agentItemRangeMatches(items, expected, 0);
    }

    /** Mirrors {@code agentItemRangeMatches}. */
    public static boolean agentItemRangeMatches(
            List<JsonNode> items, List<JsonNode> expected, int start) {
        if (start < 0 || start + expected.size() > items.size()) {
            return false;
        }
        for (int offset = 0; offset < expected.size(); offset++) {
            if (!sessionValuesMatch(items.get(start + offset), expected.get(offset))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Mirrors {@code stripReasoningItemIdForPolicy}: drops {@code id} from reasoning items when the
     * replay policy omits reasoning IDs.
     */
    public static JsonNode stripReasoningItemIdForPolicy(JsonNode item, boolean omitReasoningIds) {
        if (!omitReasoningIds || item == null || !item.isObject()
                || !"reasoning".equals(typeOf(item)) || !item.has("id")) {
            return item;
        }
        ObjectNode copy = item.deepCopy();
        copy.remove("id");
        return copy;
    }

    /**
     * Mirrors {@code storedToolOutputMatches}: checks that the checkpoint's {@code stored} tool
     * output still reconciles with the {@code selected} result and the run's {@code finalOutput}.
     *
     * <p>Plain-text outputs compare as text (with a JSON re-render check when the tool declares an
     * output schema). Structured outputs compare block by block against the projection of the
     * parsed {@code finalOutput}, and reject a projection that dropped source fields — a checkpoint
     * must not claim agreement with data the projector cannot represent.
     */
    public static boolean storedToolOutputMatches(
            JsonNode selected, JsonNode stored, String finalOutput,
            boolean isMcpTool, boolean hasOutputSchema) {
        if (stored == null || !stored.isArray()) {
            String text = toolResultText(stored);
            if (text == null || !java.util.Objects.equals(toolResultText(selected), text)) {
                return false;
            }
            if (hasOutputSchema) {
                try {
                    JsonNode value = parseJson(text);
                    if (render(value).equals(text)) {
                        return io.agenticbox.utils.SmartString.toSmartString(value).equals(finalOutput);
                    }
                } catch (RuntimeException ignored) {
                    // A plain-text result may have been written before the tool gained a schema.
                }
            }
            return text.equals(finalOutput);
        }

        if (selected == null || !selected.isArray()) {
            return false;
        }
        if (!sessionValuesMatch(canonicalBlocks(selected), canonicalBlocks(stored))) {
            return false;
        }

        JsonNode original;
        try {
            original = parseJson(finalOutput);
        } catch (RuntimeException failure) {
            return false;
        }
        if (!io.agenticbox.utils.SmartString.toSmartString(original).equals(finalOutput)) {
            return false;
        }
        // The checkpoint retains the generic tool's original object or array shape. The session
        // witnesses its block content and order. Only the MCP adapter always unwraps a single block.
        if (isMcpTool && stored.size() == 1 && original.isArray()) {
            return false;
        }
        List<JsonNode> blocks = new ArrayList<>();
        if (original.isArray()) {
            original.forEach(blocks::add);
        } else {
            blocks.add(original);
        }
        if (blocks.isEmpty() || blocks.size() != stored.size()) {
            return false;
        }
        for (int index = 0; index < blocks.size(); index++) {
            if (!structuredBlockMatches(blocks.get(index), stored.get(index))) {
                return false;
            }
        }
        return true;
    }

    private static boolean structuredBlockMatches(JsonNode block, JsonNode storedBlock) {
        var projection = ToolOutputNormalization.project(
                block, data -> ToolOutputNormalization.restoreBytePreview(data, storedBlock));
        return projection != null
                && !projection.hasUnrepresentedFields()
                && sessionValuesMatch(
                        canonicalStoredBlock(projection.item()),
                        canonicalStoredBlock(storedBlock));
    }

    /** Conversations read HTTP file URLs back as {@code {url}}; keep the URL and its metadata. */
    private static JsonNode canonicalStoredBlock(JsonNode block) {
        if (block == null || !block.isObject() || !"input_file".equals(typeOf(block))) {
            return block;
        }
        JsonNode file = block.get("file");
        if (file == null || !file.isTextual()
                || !(file.asText().startsWith("https://") || file.asText().startsWith("http://"))) {
            return block;
        }
        ObjectNode copy = block.deepCopy();
        copy.putObject("file").put("url", file.asText());
        return copy;
    }

    private static JsonNode canonicalBlocks(JsonNode array) {
        com.fasterxml.jackson.databind.node.ArrayNode canonical =
                com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        array.forEach(item -> canonical.add(canonicalStoredBlock(item)));
        return canonical;
    }

    private static String toolResultText(JsonNode output) {
        if (output == null || output.isNull()) {
            return null;
        }
        if (output.isTextual()) {
            return output.asText();
        }
        if (output.isObject()) {
            String type = typeOf(output);
            if ("text".equals(type) || "input_text".equals(type)) {
                JsonNode text = output.get("text");
                return text != null && text.isTextual() ? text.asText() : null;
            }
        }
        return null;
    }

    private static JsonNode parseJson(String text) {
        try {
            return JSON.readTree(text);
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalArgumentException("not JSON", failure);
        }
    }

    private static String render(JsonNode value) {
        return value == null ? "null" : value.toString();
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private static List<JsonNode> matchingPrefix(List<JsonNode> items, RetainedWindow window) {
        if (items.size() != window.length()) {
            return null;
        }
        List<JsonNode> selected = items.subList(0, window.prefix().size());
        if (selected.stream().anyMatch(java.util.Objects::isNull)) {
            return null;
        }
        return sessionItemArraysMatch(snapshot(selected), window.prefix()) ? selected : null;
    }

    private static List<JsonNode> snapshot(List<JsonNode> items) {
        List<JsonNode> copy = new ArrayList<>(items.size());
        for (JsonNode item : items) {
            copy.add(item == null ? null : item.deepCopy());
        }
        return copy;
    }

    private static List<JsonNode> normalizeEach(
            Function<List<JsonNode>, List<JsonNode>> comparable, List<JsonNode> items) {
        // Normalise each record separately: whole-array normalisation would lose counts.
        List<JsonNode> normalized = new ArrayList<>(items.size());
        for (JsonNode item : items) {
            List<JsonNode> single = comparable.apply(snapshot(item));
            if (single.size() != 1) {
                throw new IllegalStateException(
                        "Session normalisation must keep one record per item");
            }
            normalized.add(single.get(0));
        }
        return normalized;
    }

    private static List<JsonNode> snapshot(JsonNode item) {
        return List.of(item.deepCopy());
    }

    private static boolean singleMatch(JsonNode left, JsonNode right) {
        return sessionValuesMatch(left, right);
    }

    private static boolean sessionValuesMatch(JsonNode left, JsonNode right) {
        if (left == null || right == null) {
            return left == right;
        }
        return canonical(left).equals(canonical(right));
    }

    private static String canonical(JsonNode value) {
        return StableJson.stringify(toPlain(value));
    }

    private static Object toPlain(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isObject()) {
            Map<String, Object> map = new java.util.LinkedHashMap<>();
            Set<String> keys = new LinkedHashSet<>();
            node.fieldNames().forEachRemaining(keys::add);
            List<String> sorted = new ArrayList<>(keys);
            Collections.sort(sorted);
            for (String key : sorted) {
                map.put(key, toPlain(node.get(key)));
            }
            return map;
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>(node.size());
            node.forEach(entry -> list.add(toPlain(entry)));
            return list;
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            return node.numberValue();
        }
        return node.asText();
    }

    private static String typeOf(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        JsonNode type = item.get("type");
        return type != null && type.isTextual() ? type.textValue() : null;
    }
}
