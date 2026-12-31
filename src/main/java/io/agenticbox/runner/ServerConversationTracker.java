package io.agenticbox.runner;

import io.agenticbox.Model;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Tracks which items have already been sent to, or received from, the Responses API when the caller
 * supplies {@code conversationId} / {@code previousResponseId}, so each turn only sends its delta.
 *
 * <p>Mirrors {@code ServerConversationTracker} in {@code runner/conversation.ts}. The reference keys
 * its bookkeeping on object identity ({@code WeakSet}/{@code WeakMap}), which is what the JVM uses
 * too: {@link #sentItems} and {@link #serverItems} are identity sets, so the same produced item is
 * never sent twice. Item keys (the item's canonical JSON, as in {@code getAgentInputItemKey}) are
 * used on top of identity where the reference compares server echoes across checkpoints, because a
 * restored checkpoint rebuilds items as new instances.
 */
public final class ServerConversationTracker {

    /** Who owns the server-side continuation of an accepted response. */
    public enum OwnerType { CONVERSATION, PREVIOUS_RESPONSE }

    /** The single server-side continuation owner, mirroring {@code ServerConversationOwner}. */
    public record ServerConversationOwner(OwnerType type, String id) {
        public ServerConversationOwner {
            Objects.requireNonNull(type, "owner type");
            Objects.requireNonNull(id, "owner id");
        }
    }

    /**
     * Resolves the single server-side continuation owner for an accepted response. Mirrors
     * {@code getServerConversationOwner}: supplying both kinds of owner is ambiguous and yields
     * none, so the caller keeps the local history path.
     */
    public static ServerConversationOwner getServerConversationOwner(
            String conversationId, String previousResponseId) {
        boolean hasConversation = conversationId != null && !conversationId.isEmpty();
        boolean hasPreviousResponse = previousResponseId != null && !previousResponseId.isEmpty();
        if (hasConversation && !hasPreviousResponse) {
            return new ServerConversationOwner(OwnerType.CONVERSATION, conversationId);
        }
        if (hasPreviousResponse && !hasConversation) {
            return new ServerConversationOwner(OwnerType.PREVIOUS_RESPONSE, previousResponseId);
        }
        return null;
    }

    /** A resume boundary: the latest response id and the last response that acknowledged input. */
    public record ResumeResponseBoundary(String latestResponseId, int acknowledgingResponseIndex) {}

    /**
     * Mirrors {@code getResumeResponseBoundary}: a conversation advances with every response, while a
     * previous-response chain only advances when a response carries an id the next request can use.
     */
    public static ResumeResponseBoundary getResumeResponseBoundary(
            List<Model.Response> modelResponses, String conversationId) {
        String latestResponseId = null;
        int latestResponseIdIndex = -1;
        for (int index = 0; index < modelResponses.size(); index++) {
            Model.Response response = modelResponses.get(index);
            if (response != null && response.responseId() != null && !response.responseId().isEmpty()) {
                latestResponseId = response.responseId();
                latestResponseIdIndex = index;
            }
        }
        int acknowledging = conversationId != null && !conversationId.isEmpty()
                ? modelResponses.size() - 1
                : latestResponseIdIndex;
        return new ResumeResponseBoundary(latestResponseId, acknowledging);
    }

    private final String conversationId;
    private String previousResponseId;
    private boolean sentInitialInput;
    private final Set<Model.Item> sentItems = identitySet();
    private final Set<Model.Item> serverItems = identitySet();
    private final Map<Model.Item, Model.Item> preparedItemSources = new IdentityHashMap<>();
    private List<Model.Item> remainingInitialInput;

    public ServerConversationTracker(String conversationId, String previousResponseId) {
        this.conversationId = conversationId;
        this.previousResponseId = previousResponseId;
    }

    public String conversationId() {
        return conversationId;
    }

    public Optional<String> previousResponseId() {
        return Optional.ofNullable(previousResponseId);
    }

    /**
     * The identity the server sees for an item. Mirrors {@code getServerItemKey}: SDK-owned
     * tool-search bookkeeping ({@code toolSearchAgentName}, {@code toolSearchMcpToolNames}) is not
     * part of what the provider was given, so it is stripped before keying.
     */
    public static String getServerItemKey(Model.Item item) {
        return itemKey(item);
    }

    /**
     * Counts one unresolved tool-call correlation. Mirrors {@code incrementCorrelationCount}.
     */
    public static void incrementCorrelationCount(Map<String, Integer> counts,
                                                 io.agenticbox.runner.ToolResultCorrelation.Correlation correlation) {
        String key = io.agenticbox.runner.ToolResultCorrelation.getToolResultCorrelationKey(correlation);
        counts.merge(key, 1, Integer::sum);
    }

    /**
     * Consumes one counted correlation, reporting whether one was available. Mirrors
     * {@code consumeCorrelationCount}.
     */
    public static boolean consumeCorrelationCount(Map<String, Integer> counts,
                                                  io.agenticbox.runner.ToolResultCorrelation.Correlation correlation) {
        String key = io.agenticbox.runner.ToolResultCorrelation.getToolResultCorrelationKey(correlation);
        Integer remaining = counts.get(key);
        if (remaining == null || remaining == 0) return false;
        counts.put(key, remaining - 1);
        return true;
    }

    /**
     * Pre-populates the caches from an existing run state when resuming a server-managed run.
     * Mirrors {@code primeFromState}: everything a response already produced is considered received
     * from the server, and the original input counts as delivered once any response exists.
     */
    public void primeFromState(List<Model.Item> originalInput, List<Model.Item> generatedItems,
                               List<Model.Response> modelResponses) {
        if (sentInitialInput) return;
        List<Model.Item> originals = originalInput == null ? List.of() : originalInput;
        List<Model.Response> responses = modelResponses == null ? List.of() : modelResponses;
        boolean hasResponses = !responses.isEmpty();

        ResumeResponseBoundary boundary = getResumeResponseBoundary(responses, conversationId);
        Set<String> serverItemKeys = new java.util.HashSet<>();
        java.util.Map<String, Integer> acknowledgedCallCounts = new java.util.LinkedHashMap<>();
        for (int index = 0; index < responses.size(); index++) {
            Model.Response response = responses.get(index);
            if (response == null) continue;
            if (index < boundary.acknowledgingResponseIndex()) {
                // A response the server had already superseded leaves its calls answered by a later
                // delta, so the local results for them need no re-delivery.
                for (Model.Item item : response.items()) {
                    io.agenticbox.runner.ToolResultCorrelation.Correlation correlation =
                            callCorrelation(item);
                    if (correlation != null) incrementCorrelationCount(acknowledgedCallCounts, correlation);
                }
            }
            for (Model.Item item : response.items()) {
                serverItems.add(item);
                serverItemKeys.add(itemKey(item));
            }
        }

        if (hasResponses) {
            sentItems.addAll(originals);
            sentInitialInput = true;
            remainingInitialInput = null;
        }

        if (conversationId == null && boundary.latestResponseId() != null) {
            previousResponseId = boundary.latestResponseId();
        }

        if (hasResponses && generatedItems != null) {
            for (Model.Item item : generatedItems) {
                if (item == null) continue;
                if (serverItems.contains(item) || serverItemKeys.contains(itemKey(item))) {
                    sentItems.add(item);
                    continue;
                }
                io.agenticbox.runner.ToolResultCorrelation.Correlation correlation = resultCorrelation(item);
                if (correlation != null && consumeCorrelationCount(acknowledgedCallCounts, correlation)) {
                    // The server answered this call before the checkpoint and the local result for it
                    // must therefore already have reached it.
                    sentItems.add(item);
                }
            }
        }
    }

    /**
     * Records the items returned by the server so later deltas skip them, and captures the latest
     * response id to chain follow-up calls. Mirrors {@code trackServerItems}.
     */
    public void trackServerItems(Model.Response response) {
        if (response == null) return;
        for (Model.Item item : response.items()) {
            serverItems.add(item);
        }
        if (conversationId == null && response.responseId() != null && !response.responseId().isEmpty()) {
            previousResponseId = response.responseId();
        }
    }

    /**
     * The minimum set of items still to deliver this turn: the turn input until it is acknowledged,
     * plus every generated item the server has neither echoed nor already received. Mirrors
     * {@code prepareInput}; approval items do not exist in the JVM item model, so that skip has no
     * counterpart.
     */
    public List<Model.Item> prepareInput(List<Model.Item> originalInput, List<Model.Item> generatedItems) {
        return prepareInput(originalInput, generatedItems, List.of(), List.of());
    }

    /** Variant carrying supplemental protocol items, mirroring the reference's fourth argument list. */
    public List<Model.Item> prepareInput(List<Model.Item> originalInput, List<Model.Item> generatedItems,
                                         List<Model.Item> supplementalGeneratedItems,
                                         List<Model.Item> pendingInputItems) {
        List<Model.Item> input = new ArrayList<>();
        List<Model.Item> originals = originalInput == null ? List.of() : originalInput;
        List<Model.Item> generated = generatedItems == null ? List.of() : generatedItems;
        Set<Model.Item> pending = pendingInputItems == null || pendingInputItems.isEmpty()
                ? identitySet()
                : identitySetOf(pendingInputItems);

        if (!sentInitialInput) {
            input.addAll(originals);
            for (Model.Item item : originals) registerPreparedItemSource(item, item);
            remainingInitialInput = new ArrayList<>(originals);
            sentInitialInput = true;
        } else if (remainingInitialInput != null && !remainingInitialInput.isEmpty()) {
            input.addAll(remainingInitialInput);
            for (Model.Item item : remainingInitialInput) registerPreparedItemSource(item, item);
        }

        Set<Model.Item> alreadyPrepared = identitySetOf(input);
        List<Model.Item> generatedForInput = new ArrayList<>();
        for (Model.Item item : generated) {
            if (item == null) continue;
            if (alreadyPrepared.contains(item)) continue;
            if (!pending.contains(item) && (sentItems.contains(item) || serverItems.contains(item))) {
                continue;
            }
            generatedForInput.add(item);
        }
        for (Model.Item item : generatedForInput) {
            registerPreparedItemSource(item, item);
        }
        input.addAll(generatedForInput);

        if (supplementalGeneratedItems != null) {
            input.addAll(filterSupplementalGeneratedItems(supplementalGeneratedItems, generatedForInput));
        }
        return List.copyOf(input);
    }

    /**
     * Marks the provided originals as delivered so later turns stop resending them and consumed
     * initial input is dropped. Mirrors {@code markInputAsSent} without the filter-specific branches
     * the JVM path does not produce.
     */
    public void markInputAsSent(List<Model.Item> items) {
        markInputAsSent(items, false, null);
    }

    public void markInputAsSent(List<Model.Item> items, boolean filterApplied,
                                List<Model.Item> allTurnItems) {
        Set<Model.Item> delivered = identitySet();
        addDeliveredItems(delivered, items);
        if (filterApplied && allTurnItems != null) {
            addDeliveredItems(delivered, allTurnItems);
        }
        updateRemainingInitialInput(delivered, filterApplied);
    }

    /** True when the tracker has delivered the initial turn input to the server. */
    public boolean sentInitialInput() {
        return sentInitialInput;
    }

    private void addDeliveredItems(Set<Model.Item> delivered, List<Model.Item> items) {
        if (items == null) return;
        for (Model.Item item : items) {
            if (item == null || delivered.contains(item)) continue;
            Model.Item source = resolvePreparedItemSource(item);
            delivered.add(source);
            sentItems.add(source);
        }
    }

    private void registerPreparedItemSource(Model.Item prepared, Model.Item source) {
        if (prepared == null) return;
        preparedItemSources.put(prepared, source == null ? prepared : source);
    }

    private Model.Item resolvePreparedItemSource(Model.Item item) {
        Model.Item source = preparedItemSources.get(item);
        return source == null ? item : source;
    }

    private void updateRemainingInitialInput(Set<Model.Item> delivered, boolean dropRemainingInitialInput) {
        if (remainingInitialInput == null || remainingInitialInput.isEmpty() || delivered.isEmpty()) {
            if (dropRemainingInitialInput) remainingInitialInput = null;
            return;
        }
        List<Model.Item> remaining = new ArrayList<>(remainingInitialInput.size());
        for (Model.Item item : remainingInitialInput) {
            if (!delivered.contains(item)) remaining.add(item);
        }
        if (remaining.isEmpty() || dropRemainingInitialInput) {
            remainingInitialInput = null;
        } else {
            remainingInitialInput = remaining;
        }
    }

    /** Mirrors {@code filterSupplementalGeneratedItems}: sent/echoed items and duplicate results drop out. */
    private List<Model.Item> filterSupplementalGeneratedItems(
            List<Model.Item> supplemental, List<Model.Item> preparedGeneratedItems) {
        Set<String> preparedResultCalls = new java.util.HashSet<>();
        for (Model.Item item : preparedGeneratedItems) {
            if (item != null && item.kind() == Model.Kind.TOOL_RESULT) preparedResultCalls.add(item.id());
        }
        List<Model.Item> kept = new ArrayList<>();
        for (Model.Item item : supplemental) {
            if (item == null) continue;
            if (sentItems.contains(item) || serverItems.contains(item)) continue;
            if (item.kind() == Model.Kind.TOOL_RESULT && preparedResultCalls.contains(item.id())) continue;
            kept.add(item);
        }
        return kept;
    }

    /**
     * The correlation a tool call opens, in the reference's result-oriented vocabulary: a coarse
     * {@code TOOL_CALL} is always answered by a {@code TOOL_RESULT} carrying the same id.
     */
    private static io.agenticbox.runner.ToolResultCorrelation.Correlation callCorrelation(Model.Item item) {
        if (item == null || item.kind() != Model.Kind.TOOL_CALL || item.id() == null) return null;
        return new io.agenticbox.runner.ToolResultCorrelation.Correlation(
                Model.Kind.TOOL_RESULT.name(), item.id());
    }

    /** The correlation a tool result answers, or null when the item is not a tool result. */
    private static io.agenticbox.runner.ToolResultCorrelation.Correlation resultCorrelation(Model.Item item) {
        if (item == null || item.kind() != Model.Kind.TOOL_RESULT || item.id() == null) return null;
        return new io.agenticbox.runner.ToolResultCorrelation.Correlation(
                Model.Kind.TOOL_RESULT.name(), item.id());
    }

    /**
     * Item identity across checkpoints: the coarse JVM item carries its call id and tool name, which
     * is the same evidence {@code getAgentInputItemKey} uses for tool items.
     */
    private static String itemKey(Model.Item item) {
        var protocol = ItemBridge.protocolJson(item);
        String type = protocol.path("type").asText("");
        if ("tool_search_output".equals(type) && protocol.isObject()) {
            var stripped = (com.fasterxml.jackson.databind.node.ObjectNode) protocol.deepCopy();
            stripped.remove("toolSearchAgentName");
            stripped.remove("toolSearchMcpToolNames");
            return canonicalJson(stripped);
        }
        return canonicalJson(protocol);
    }

    /**
     * Mirrors {@code JSON.stringify(item, agentInputSerializationReplacer)}: the key is the item's
     * whole content, not just its kind and ids, so two items that differ only in payload are distinct.
     * Keys are emitted in sorted order so a re-decoded item keeps the same key.
     */
    private static String canonicalJson(com.fasterxml.jackson.databind.JsonNode node) {
        var builder = new StringBuilder();
        appendCanonical(node, builder);
        return builder.toString();
    }

    private static void appendCanonical(com.fasterxml.jackson.databind.JsonNode node,
                                        StringBuilder out) {
        if (node == null || node.isNull()) {
            out.append("null");
            return;
        }
        if (node.isNumber() || node.isBoolean()) {
            out.append(node);
            return;
        }
        if (node.isTextual()) {
            out.append('"').append(node.asText().replace("\\", "\\\\").replace("\"", "\\\""))
                    .append('"');
            return;
        }
        if (node.isArray()) {
            out.append('[');
            for (int index = 0; index < node.size(); index++) {
                if (index > 0) out.append(',');
                appendCanonical(node.get(index), out);
            }
            out.append(']');
            return;
        }
        var fields = new java.util.ArrayList<String>();
        node.fieldNames().forEachRemaining(fields::add);
        java.util.Collections.sort(fields);
        out.append('{');
        for (int index = 0; index < fields.size(); index++) {
            if (index > 0) out.append(',');
            out.append('"').append(fields.get(index)).append("\":");
            appendCanonical(node.get(fields.get(index)), out);
        }
        out.append('}');
    }

    private static Set<Model.Item> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static Set<Model.Item> identitySetOf(List<Model.Item> items) {
        Set<Model.Item> set = identitySet();
        for (Model.Item item : items) {
            if (item != null) set.add(item);
        }
        return set;
    }
}
