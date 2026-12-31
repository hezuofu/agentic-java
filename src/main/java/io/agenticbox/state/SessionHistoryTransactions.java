package io.agenticbox.state;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.HistoryTransaction;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import io.agenticbox.runner.AgentInputItems;
import io.agenticbox.runner.ItemBridge;
import io.agenticbox.runner.SessionItems;
import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds and canonicalises session-history transactions, mirroring
 * {@code buildPendingSessionHistoryTransaction}, {@code canonicalizeSessionHistoryTransaction} and
 * {@code getSessionHistoryTransactionOperationId} from {@code runner/sessionPersistence.ts}.
 *
 * <p>A transaction is the unit a session applies atomically: the input prefix of the blocked turn
 * followed by the output items the turn owns, or an expected suffix and its replacement. Canonical
 * form matters because the transaction is written into durable run state, so its items are
 * round-tripped through JSON before they reach a session.</p>
 */
public final class SessionHistoryTransactions {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TYPE_APPEND = "append_items";
    private static final String TYPE_REPLACE = "replace_suffix";

    private SessionHistoryTransactions() {
    }

    /**
     * Mirrors {@code getSessionHistoryTransactionOperationId}: the same turn persisting the same
     * range under the same kind yields the same operation, so a retry replays instead of appending.
     */
    public static String operationId(String transactionId, int turn, String transactionKind,
                                     int alreadyPersistedCount, int persistedItemCount) {
        return String.join(":", String.valueOf(transactionId), String.valueOf(turn),
                String.valueOf(transactionKind), String.valueOf(alreadyPersistedCount),
                String.valueOf(persistedItemCount));
    }

    /**
     * Mirrors {@code buildPendingSessionHistoryTransaction}: resolves the transaction's run-item
     * indexes against the generated items and assembles the operation it describes.
     *
     * @param pending the transaction bookkeeping carried by the run state
     * @param generated every run item of the current turn, indexed by the pending indexes
     * @param prefixItems the turn's frozen input items, which precede the items it owns
     * @param reasoningItemIdPolicy how reasoning ids are treated on the way to storage
     */
    public static HistoryTransaction build(PendingSessionHistoryTransaction pending,
                                           List<Model.Item> generated,
                                           List<Model.Item> prefixItems,
                                           AgentInputItems.ReasoningItemIdPolicy reasoningItemIdPolicy) {
        Objects.requireNonNull(pending, "pending");
        if (reasoningItemIdPolicy == null) {
            throw new UserError("Session history transaction reasoning-item policy is missing.");
        }
        var runItems = selectByIndexes(pending.runItemIndexes(), generated);
        var replacementItems = selectByIndexes(pending.replaceRunItemIndexes(), generated);
        var items = normalized(concatenate(prefixItems,
                outputItems(runItems, reasoningItemIdPolicy)));
        if (PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND.equals(pending.transactionKind())) {
            if (items.isEmpty()) {
                throw new UserError("Pending blocked session history transaction cannot be empty.");
            }
            return canonicalize(new HistoryTransaction.AppendItems(items));
        }
        var expectedSuffix = normalized(outputItems(replacementItems, reasoningItemIdPolicy));
        if (expectedSuffix.isEmpty() || items.isEmpty()) {
            throw new UserError(
                    "Pending accepted session history transaction requires a non-empty suffix and replacement.");
        }
        return canonicalize(new HistoryTransaction.ReplaceSuffix(expectedSuffix, items));
    }

    /**
     * Mirrors {@code canonicalizeSessionHistoryTransaction}: the transaction must survive a JSON
     * round trip, since it is stored in durable run state and replayed from there.
     */
    public static HistoryTransaction canonicalize(HistoryTransaction transaction) {
        Objects.requireNonNull(transaction, "transaction");
        try {
            if (transaction instanceof HistoryTransaction.AppendItems append) {
                return new HistoryTransaction.AppendItems(roundTrip(append.items(), "items"));
            }
            if (transaction instanceof HistoryTransaction.ReplaceSuffix replace) {
                return new HistoryTransaction.ReplaceSuffix(
                        roundTrip(replace.expectedSuffix(), "expectedSuffix"),
                        roundTrip(replace.replacement(), "replacement"));
            }
        } catch (UserError error) {
            throw error;
        } catch (RuntimeException error) {
            throw new UserError(
                    "Session history transaction cannot be represented in durable RunState JSON.");
        }
        throw new UserError("Session history transaction is invalid.");
    }

    /**
     * Mirrors {@code hasBlockedOutputExecutionEffect}: a blocked turn still has effects to replay
     * when any index survives {@code selectRunItemIndexesForBlockedOutput}, or when an executed
     * result sits past the persisted mark.
     */
    public static boolean hasBlockedOutputExecutionEffect(List<Model.Item> items,
                                                          int unpersistedStartIndex) {
        return io.agenticbox.runner.BlockedOutputSelection
                .hasBlockedOutputExecutionEffect(items, unpersistedStartIndex);
    }

    /**
     * Mirrors the early return of {@code releaseUnusedSessionHistoryTransactionBinding}: the binding
     * survives while a pending transaction, a blocked suffix or a replayable effect still needs it.
     */
    public static boolean keepsBinding(boolean hasPendingTransaction, boolean hasBlockedStart,
                                       boolean hasDeferredItems, boolean hasBlockedOutputEffect) {
        return hasPendingTransaction || hasBlockedStart || hasDeferredItems || hasBlockedOutputEffect;
    }

    /**
     * Mirrors the early return of {@code releaseProvisionalSessionHistoryTransactionBinding}: a
     * provisional binding is only dropped when it is the one being released and nothing relies on it.
     */
    public static boolean keepsProvisionalBinding(String provisionalSessionId, String boundSessionId,
                                                  boolean hasPendingTransaction,
                                                  boolean hasBlockedStart,
                                                  boolean hasDeferredItems) {
        if (provisionalSessionId == null || !provisionalSessionId.equals(boundSessionId)) return true;
        return hasPendingTransaction || hasBlockedStart || hasDeferredItems;
    }

    /**
     * Mirrors {@code assertBlockedSessionSuffixMatches}'s comparison: the stored history must end with
     * the expected suffix, so a replacement cannot overwrite items this turn does not own.
     */
    public static void assertBlockedSuffix(List<Model.Item> storedItems,
                                           List<Model.Item> expectedSuffix) {
        var stored = normalized(storedItems == null ? List.of() : storedItems);
        var expected = normalized(expectedSuffix == null ? List.of() : expectedSuffix);
        if (expected.isEmpty() || stored.size() < expected.size()) {
            throw new UserError("Session history suffix no longer matches the transaction precondition.");
        }
        int start = stored.size() - expected.size();
        if (!stored.subList(start, stored.size()).equals(expected)) {
            throw new UserError("Session history suffix no longer matches the transaction precondition.");
        }
    }

    private static List<Model.Item> selectByIndexes(List<Integer> indexes, List<Model.Item> generated) {
        var selected = new ArrayList<Model.Item>(indexes.size());
        var seen = new java.util.HashSet<Integer>();
        for (var index : indexes) {
            if (index == null || index < 0 || index >= generated.size() || !seen.add(index)) {
                throw new UserError(
                        "Session history transaction run items do not belong to the current RunState.");
            }
            selected.add(generated.get(index));
        }
        return List.copyOf(selected);
    }

    private static List<Model.Item> outputItems(List<Model.Item> runItems,
                                                AgentInputItems.ReasoningItemIdPolicy policy) {
        if (runItems.isEmpty()) return List.of();
        var protocol = new ArrayList<com.fasterxml.jackson.databind.JsonNode>(runItems.size());
        for (var item : runItems) protocol.add(ItemBridge.protocolJson(item));
        var extracted = AgentInputItems.extractOutputItemsFromRunItems(protocol, policy);
        return toLegacy(extracted);
    }

    private static List<Model.Item> concatenate(List<Model.Item> prefix, List<Model.Item> owned) {
        var combined = new ArrayList<Model.Item>(prefix.size() + owned.size());
        combined.addAll(prefix);
        combined.addAll(owned);
        return combined;
    }

    /** Mirrors {@code normalizeItemsForSessionPersistence} on the legacy item projection. */
    private static List<Model.Item> normalized(List<Model.Item> items) {
        if (items.isEmpty()) return List.of();
        var protocol = new ArrayList<com.fasterxml.jackson.databind.JsonNode>(items.size());
        for (var item : items) protocol.add(ItemBridge.protocolJson(item));
        return toLegacy(SessionItems.normalizeItemsForSessionPersistence(protocol));
    }

    private static List<Model.Item> toLegacy(List<com.fasterxml.jackson.databind.JsonNode> items) {
        var legacy = new ArrayList<Model.Item>(items.size());
        for (var item : items) legacy.add(legacyOf(item));
        return List.copyOf(legacy);
    }

    /**
     * Projects protocol JSON onto the legacy item shape without re-validating it. The reference parses
     * each item through the protocol schema, but this port's legacy items legitimately carry bare
     * payloads (a plain assistant string, for instance), so requiring full protocol validity here
     * would reject history the runner itself produced.
     */
    private static Model.Item legacyOf(com.fasterxml.jackson.databind.JsonNode node) {
        String type = node.path("type").asText("");
        return switch (type) {
            case "message" -> switch (node.path("role").asText("")) {
                case "system" -> new Model.Item(Model.Kind.SYSTEM, null, null, node);
                case "assistant" -> new Model.Item(Model.Kind.ASSISTANT, null, null, node);
                case "user" -> new Model.Item(Model.Kind.USER, null, null, node);
                default -> new Model.Item(Model.Kind.OTHER, null, null, node);
            };
            case "function_call" -> new Model.Item(Model.Kind.TOOL_CALL,
                    textOrNull(node, "callId"), textOrNull(node, "name"), node);
            case "function_call_result" -> new Model.Item(Model.Kind.TOOL_RESULT,
                    textOrNull(node, "callId"), textOrNull(node, "name"), node);
            default -> new Model.Item(Model.Kind.OTHER, null, null, node);
        };
    }

    private static String textOrNull(com.fasterxml.jackson.databind.JsonNode node, String field) {
        var value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    /**
     * Mirrors {@code JSON.parse(JSON.stringify(...))} plus the per-item parse: each item must be an
     * object that decodes back into a protocol item, otherwise the transaction cannot be stored.
     */
    private static List<Model.Item> roundTrip(List<Model.Item> items, String field) {
        if (items == null) throw new UserError("Session history transaction items are invalid.");
        var decoded = new ArrayList<Model.Item>(items.size());
        for (var item : items) {
            var node = item == null ? null : item.data();
            if (node == null || !node.isObject()) {
                throw new UserError("Session history transaction items are invalid.");
            }
            var copy = MAPPER.convertValue(node, com.fasterxml.jackson.databind.JsonNode.class);
            decoded.add(legacyOf(copy));
        }
        return List.copyOf(decoded);
    }

    private static boolean executed(com.fasterxml.jackson.databind.JsonNode result) {
        String status = result.path("status").asText("");
        return "executed".equals(status) || "completed".equals(status);
    }

    /** Serialises the canonical wire shape, used by the run-state encoder and by tests. */
    public static com.fasterxml.jackson.databind.node.ObjectNode toJson(HistoryTransaction transaction) {
        Objects.requireNonNull(transaction, "transaction");
        var node = MAPPER.createObjectNode();
        if (transaction instanceof HistoryTransaction.AppendItems append) {
            node.put("type", TYPE_APPEND);
            node.set("items", itemsNode(append.items()));
            return node;
        }
        var replace = (HistoryTransaction.ReplaceSuffix) transaction;
        node.put("type", TYPE_REPLACE);
        node.set("expectedSuffix", itemsNode(replace.expectedSuffix()));
        node.set("replacement", itemsNode(replace.replacement()));
        return node;
    }

    private static com.fasterxml.jackson.databind.node.ArrayNode itemsNode(List<Model.Item> items) {
        var array = MAPPER.createArrayNode();
        for (var item : items) array.add(ItemBridge.protocolJson(item));
        return array;
    }
}
