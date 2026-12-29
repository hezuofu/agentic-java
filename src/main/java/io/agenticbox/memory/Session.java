package io.agenticbox.memory;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.List;
import java.util.Optional;

/**
 * Persistent session store for conversation history, mirroring {@code Session} in
 * {@code packages/agentic/src/memory/session.ts}.
 *
 * <p>This port is synchronous and operates on {@link Model.Item}. Optional
 * hooks ({@code prepareHistoryItemForModelInput}, {@code replaceHistoryWithCompaction},
 * etc.) are provided as default no-ops so implementations opt in explicitly.</p>
 */
public interface Session {

    String getSessionId();

    /** Retrieves the full conversation history in chronological order. */
    List<Model.Item> getItems();

    /** Retrieves the most recent {@code limit} items in chronological order. */
    default List<Model.Item> getItems(int limit) {
        List<Model.Item> items = getItems();
        if (limit <= 0 || items.isEmpty()) {
            return List.of();
        }
        int start = Math.max(items.size() - limit, 0);
        return items.subList(start, items.size());
    }

    /**
     * Optionally rewrite a stored history item before it is sent back to the model
     * (e.g. strip provider-managed replay metadata). Default identity.
     */
    default Model.Item prepareHistoryItemForModelInput(Model.Item item) {
        return item;
    }

    /**
     * Optionally normalize stored and expected history before persistence
     * reconciliation compares them. Default identity.
     */
    default List<Model.Item> prepareHistoryItemsForPersistenceComparison(List<Model.Item> items) {
        return items;
    }

    /** Whether reasoning item IDs must be preserved when persisting generated output. */
    default boolean preserveReasoningItemIdsForPersistence() {
        return false;
    }

    /** Appends new items to the conversation history. */
    void addItems(List<Model.Item> items);

    /**
     * Optionally replace the logical session history with a compaction marker and its
     * retained suffix without resetting the session identity. Default no-op; sessions
     * that support compaction should override.
     */
    default void replaceHistoryWithCompaction(List<Model.Item> items) {
        // Implementations may append the replacement when their backend treats the
        // leading compaction item as the authoritative replay boundary.
    }

    /** Removes and returns the most recent item, if one exists. */
    Optional<Model.Item> popItem();

    /** Removes all items and resets session state. */
    void clearSession();

    // ------------------------------------------------------------------
    // Capability interfaces
    // ------------------------------------------------------------------

    /** Session that also receives the active run context for every history operation. */
    interface RunContextAwareSession<TContext> extends Session {
        boolean acceptsRunContext();

        List<Model.Item> getItems(int limit, TContext runContext);

        void addItems(List<Model.Item> items, TContext runContext);

        default void replaceHistoryWithCompaction(List<Model.Item> items, TContext runContext) {
        }

        Optional<Model.Item> popItem(TContext runContext);

        void clearSession(TContext runContext);
    }

    /** Session that can apply persisted-history mutations (e.g. {@code replace_function_call}). */
    interface SessionHistoryRewriteAwareSession extends Session {
        void applyHistoryMutations(SessionHistoryRewriteArgs args);
    }

    /** Session that can apply atomic, idempotent history transactions. */
    interface SessionHistoryTransactionAwareSession extends Session {
        void applyHistoryTransaction(SessionHistoryTransactionArgs args);
    }

    /** Session that can run compaction logic after a completed turn is persisted. */
    interface OpenAIResponsesCompactionAwareSession extends Session {
        OpenAIResponsesCompactionResult runCompaction(OpenAIResponsesCompactionArgs args);

        /** Context-aware overload used by runners for context-aware sessions. */
        default OpenAIResponsesCompactionResult runCompaction(
                OpenAIResponsesCompactionArgs args, io.agenticbox.Agent.Context runContext) {
            return runCompaction(args);
        }

        /** Ownership-aware invocation including the latest successful model exchange. */
        default OpenAIResponsesCompactionResult runCompaction(
                OpenAIResponsesCompactionArgs args,
                io.agenticbox.Agent.Context runContext,
                Object ownership,
                OpenAIResponsesCompactionModelExchange modelExchange) {
            return runCompaction(args, runContext);
        }

        default OpenAIResponsesCompactionResult runCompaction() {
            return runCompaction(null);
        }
    }

    /** Compaction-aware session that binds automatic replacement to a live history read. */
    interface OpenAIResponsesCompactionOwnershipAwareSession extends OpenAIResponsesCompactionAwareSession {
        /** History plus the backend receipt used for optimistic compaction replacement. */
        record CompactionSnapshot(List<Model.Item> items, Object ownership) {
            public CompactionSnapshot {
                items = List.copyOf(items);
            }
        }

        /** Reads history and captures the current compaction ownership receipt. */
        CompactionSnapshot getItemsWithCompactionOwnership(Agent.Context runContext);

        /** Convenience overload for callers without a run context. */
        default CompactionSnapshot getItemsWithCompactionOwnership() {
            return getItemsWithCompactionOwnership(null);
        }

        /** Appends items while preserving the current compaction ownership receipt. */
        void addItemsWithCompactionOwnership(
                List<Model.Item> items, Object ownership, Agent.Context runContext);

        /** Convenience overload for implementations and callers without a run context. */
        default void addItemsWithCompactionOwnership(List<Model.Item> items, Object ownership) {
            addItemsWithCompactionOwnership(items, ownership, null);
        }

        /** Preserve the identity of a paused local call and its result in storage. */
        default Model.Item prepareCompactionApprovalForPersistence(Model.Item item, String approvalId) {
            return item;
        }

        /** Preserve pause identity when comparing an unacknowledged append with storage. */
        default List<Model.Item> preparePendingWriteForComparison(List<Model.Item> items) {
            return items;
        }
    }

    // ------------------------------------------------------------------
    // Type guards (mirror the is*Session helpers)
    // ------------------------------------------------------------------

    static boolean isOpenAIResponsesCompactionOwnershipAwareSession(Session session) {
        return session instanceof OpenAIResponsesCompactionOwnershipAwareSession;
    }

    static boolean isOpenAIResponsesCompactionAwareSession(Session session) {
        return session instanceof OpenAIResponsesCompactionAwareSession;
    }

    static boolean isRunContextAwareSession(Session session) {
        return session instanceof RunContextAwareSession;
    }

    static boolean isSessionHistoryRewriteAwareSession(Session session) {
        return session instanceof SessionHistoryRewriteAwareSession;
    }

    static boolean isSessionHistoryTransactionAwareSession(Session session) {
        return session instanceof SessionHistoryTransactionAwareSession;
    }
}
