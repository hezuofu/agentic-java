package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Applies {@link CallModelInputFilter} to the prepared model input and reports where each filtered
 * item came from. Mirrors {@code applyCallModelInputFilter} in {@code runner/conversation.ts}.
 *
 * <p>The reference clones items so a filter cannot mutate cached state and tracks clone-to-original
 * pointers in a {@code WeakMap}. JVM items are immutable records, so no defensive copy is needed;
 * instead the filter receives the item payload as JSON, and {@link Result#sourceItems()} maps each
 * returned item back to the original by key (content match) or, failing that, by position
 * (fallback). The reference's {@code identity} match kind therefore only occurs when no filter runs,
 * because every filtered item is reconstructed from JSON.</p>
 */
public final class FilterApplication {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Outcome of a filter application. Mirrors {@code FilterApplicationResult}: {@code modelInput}
     * is what goes on the wire, {@code sourceItems} maps each entry back to the original item it
     * replaces (null entries are filter-injected items), and {@code persistedItems} is the copy a
     * session stores.
     */
    public record Result(
            List<Model.Item> modelInput,
            String instructions,
            List<Model.Item> sourceItems,
            List<Model.Item> persistedItems,
            List<String> sourceMatchKinds,
            boolean filterApplied,
            boolean preserveInputIdentity) {

        public Result {
            modelInput = List.copyOf(modelInput);
            sourceItems = java.util.Collections.unmodifiableList(new ArrayList<>(sourceItems));
            persistedItems = List.copyOf(persistedItems);
            sourceMatchKinds = List.copyOf(sourceMatchKinds);
        }

        /** The source item at {@code index}, or null when the filter injected that item. */
        public Model.Item sourceAt(int index) {
            return sourceItems.get(index);
        }
    }

    private FilterApplication() {}

    /** Match kind reported when an item is the prepared original itself. */
    public static final String KIND_IDENTITY = "identity";
    /** Match kind reported when a filtered item matched an original by key. */
    public static final String KIND_CONTENT = "content";
    /** Match kind reported when a filtered item only matched an original by position. */
    public static final String KIND_FALLBACK = "fallback";
    /** Match kind reported when the filter produced an item with no original behind it. */
    public static final String KIND_INJECTED = "injected";

    /**
     * Runs the filter over {@code inputItems}. When {@code filter} is null the input is only
     * deduplicated (keeping the latest copy of each key), matching the reference's
     * no-filter branch.
     */
    public static Result apply(Agent agent, CallModelInputFilter filter, Object context,
                               List<Model.Item> inputItems, String instructions) {
        boolean preserveInputIdentity = filter != null && filter.preserveInputIdentity();
        if (filter == null) {
            List<Model.Item> normalized = deduplicatePreferringLatest(inputItems);
            List<Model.Item> sources = new ArrayList<>(normalized);
            List<String> kinds = new ArrayList<>(normalized.size());
            for (int index = 0; index < normalized.size(); index++) kinds.add(KIND_IDENTITY);
            return new Result(normalized, instructions, sources, List.copyOf(normalized), kinds,
                    false, preserveInputIdentity);
        }

        ObjectNode modelData = JSON.createObjectNode();
        ArrayNode inputArray = modelData.putArray("input");
        for (Model.Item item : inputItems) inputArray.add(itemToJson(item));
        if (instructions == null) modelData.putNull("instructions");
        else modelData.put("instructions", instructions);

        JsonNode filtered;
        try {
            filtered = filter.apply(new CallModelInputFilterArgs(modelData, agent, context));
        } catch (Exception failure) {
            // Mirrors the reference: the failure is annotated on the span and rethrown unchanged.
            throw failure instanceof RuntimeException runtime
                    ? runtime
                    : new UserError("callModelInputFilter failed: " + failure.getMessage());
        }
        if (filtered == null || !filtered.isObject() || !filtered.path("input").isArray()) {
            throw new UserError(
                    "callModelInputFilter must return a ModelInputData object with an input array.");
        }

        List<Model.Item> returned = new ArrayList<>();
        for (JsonNode node : filtered.path("input")) {
            if (!node.isObject()) {
                throw new UserError("callModelInputFilter returned a non-object input item.");
            }
            try {
                returned.add(itemFromJson(node));
            } catch (RuntimeException failure) {
                throw new UserError("callModelInputFilter returned an invalid input item.");
            }
        }
        List<Model.Item> normalized = deduplicatePreferringLatest(returned);

        // Reserve originals in the same order the reference does: exact content matches first,
        // positional fallbacks only after every key match has been claimed.
        Map<String, List<Model.Item>> pool = new LinkedHashMap<>();
        for (Model.Item item : deduplicatePreferringLatest(inputItems)) {
            if (item == null) continue;
            pool.computeIfAbsent(itemKey(item), key -> new ArrayList<>()).add(item);
        }
        List<Model.Item> fallbackOriginals = new ArrayList<>();
        for (Model.Item item : deduplicatePreferringLatest(inputItems)) {
            if (item != null) fallbackOriginals.add(item);
        }

        List<Model.Item> sources = new ArrayList<>(normalized.size());
        for (int index = 0; index < normalized.size(); index++) sources.add(null);
        List<String> kinds = new ArrayList<>(normalized.size());
        for (int index = 0; index < normalized.size(); index++) kinds.add(KIND_INJECTED);

        for (int index = 0; index < normalized.size(); index++) {
            List<Model.Item> candidates = pool.get(itemKey(normalized.get(index)));
            if (candidates == null || candidates.isEmpty()) continue;
            Model.Item original = candidates.remove(0);
            fallbackOriginals.remove(original);
            sources.set(index, original);
            kinds.set(index, KIND_CONTENT);
        }
        for (int index = 0; index < normalized.size(); index++) {
            if (sources.get(index) != null) continue;
            if (fallbackOriginals.isEmpty()) break;
            Model.Item original = fallbackOriginals.remove(0);
            sources.set(index, original);
            kinds.set(index, KIND_FALLBACK);
        }

        String resultingInstructions = instructions;
        JsonNode instructionsNode = filtered.get("instructions");
        if (instructionsNode != null && !instructionsNode.isNull() && instructionsNode.isTextual()) {
            resultingInstructions = instructionsNode.textValue();
        } else if (instructionsNode != null && instructionsNode.isNull()) {
            resultingInstructions = null;
        }
        return new Result(normalized, resultingInstructions, sources, List.copyOf(normalized), kinds,
                true, preserveInputIdentity);
    }

    /**
     * Deduplicates items by their key, keeping the latest copy at the position of the first one.
     * Mirrors {@code deduplicateAgentInputItemsPreferringLatest} without the reference's causal
     * precursor anchor nuance (the coarse item model has no {@code tool_search_call} ordering).
     */
    public static List<Model.Item> deduplicatePreferringLatest(List<Model.Item> items) {
        Map<String, Integer> anchorIndexByKey = new LinkedHashMap<>();
        Map<String, Model.Item> latestByKey = new LinkedHashMap<>();
        for (int index = 0; index < items.size(); index++) {
            Model.Item item = items.get(index);
            if (item == null) continue;
            String key = itemKey(item);
            latestByKey.put(key, item);
            anchorIndexByKey.putIfAbsent(key, index);
        }
        List<Model.Item> deduplicated = new ArrayList<>(items.size());
        for (int index = 0; index < items.size(); index++) {
            Model.Item item = items.get(index);
            if (item == null) { deduplicated.add(null); continue; }
            String key = itemKey(item);
            if (anchorIndexByKey.get(key) == index) deduplicated.add(latestByKey.get(key));
        }
        return deduplicated;
    }

    /** The key two items must share to be considered the same payload. */
    public static String itemKey(Model.Item item) {
        return item.kind() + "|" + (item.id() == null ? "" : item.id())
                + "|" + (item.name() == null ? "" : item.name()) + "|"
                + (item.data() == null ? "null" : item.data().toString());
    }

    /** The JSON shape {@link #itemFromJson} reads back: the same one the checkpoint stores. */
    static ObjectNode itemToJson(Model.Item item) {
        ObjectNode node = JSON.createObjectNode();
        node.put("kind", item.kind().name());
        if (item.id() == null) node.putNull("id"); else node.put("id", item.id());
        if (item.name() == null) node.putNull("name"); else node.put("name", item.name());
        node.set("data", item.data() == null ? JSON.nullNode() : item.data());
        return node;
    }

    static Model.Item itemFromJson(JsonNode node) {
        String kindText = node.path("kind").asText(null);
        if (kindText == null) throw new IllegalArgumentException("Missing item kind");
        Model.Kind kind;
        try {
            kind = Model.Kind.valueOf(kindText);
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("Unknown item kind: " + kindText);
        }
        JsonNode id = node.get("id");
        JsonNode name = node.get("name");
        JsonNode data = node.get("data");
        return new Model.Item(kind,
                id == null || id.isNull() ? null : id.asText(),
                name == null || name.isNull() ? null : name.asText(),
                data == null || data.isNull() ? null : data);
    }

    /** Keys touched by a filter run, exposed for callers that need to compare inputs. */
    public static List<String> keys(List<Model.Item> items) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (Model.Item item : items) if (item != null) keys.add(itemKey(item));
        return List.copyOf(keys);
    }
}
