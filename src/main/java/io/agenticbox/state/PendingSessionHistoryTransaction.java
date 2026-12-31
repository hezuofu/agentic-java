package io.agenticbox.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Objects;

/**
 * The session-history transaction the current turn is running under, mirroring
 * {@code PendingSessionHistoryTransaction} in {@code src/runState.ts}.
 *
 * <p>A transaction distinguishes an append that was blocked by an unacknowledged write from one
 * that replaces items already considered accepted, and it names the generated-item indexes whose
 * persistence is deferred until the source turn is durable. It travels with a checkpoint so a
 * resumed run keeps the same bookkeeping.</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PendingSessionHistoryTransaction(
        String operationId,
        /** {@code blocked_append} or {@code accepted_replace}. */
        String transactionKind,
        List<Integer> runItemIndexes,
        List<Integer> replaceRunItemIndexes,
        int alreadyPersistedCount,
        int persistedItemCount,
        List<Integer> deferredItemIndexes) {

    public static final String KIND_BLOCKED_APPEND = "blocked_append";
    public static final String KIND_ACCEPTED_REPLACE = "accepted_replace";

    public PendingSessionHistoryTransaction {
        operationId = Objects.requireNonNull(operationId, "operationId");
        if (operationId.isBlank()) throw new IllegalArgumentException("operationId must not be blank");
        transactionKind = Objects.requireNonNull(transactionKind, "transactionKind");
        if (!KIND_BLOCKED_APPEND.equals(transactionKind)
                && !KIND_ACCEPTED_REPLACE.equals(transactionKind)) {
            throw new IllegalArgumentException("Unknown session history transaction kind");
        }
        runItemIndexes = indexes(runItemIndexes, "runItemIndexes");
        replaceRunItemIndexes = indexes(replaceRunItemIndexes, "replaceRunItemIndexes");
        deferredItemIndexes = indexes(deferredItemIndexes, "deferredItemIndexes");
        if (alreadyPersistedCount < 0 || persistedItemCount < 0) {
            throw new IllegalArgumentException("Invalid persisted item range");
        }
    }

    /** A transaction with no replacing indexes but with deferred ones. */
    public PendingSessionHistoryTransaction(String operationId, String transactionKind,
                                           List<Integer> runItemIndexes,
                                           int alreadyPersistedCount, int persistedItemCount,
                                           List<Integer> deferredItemIndexes) {
        this(operationId, transactionKind, runItemIndexes, List.of(), alreadyPersistedCount,
                persistedItemCount, deferredItemIndexes);
    }

    /** A transaction with no replacing or deferred indexes. */
    public PendingSessionHistoryTransaction(String operationId, String transactionKind,
                                           List<Integer> runItemIndexes,
                                           int alreadyPersistedCount, int persistedItemCount) {
        this(operationId, transactionKind, runItemIndexes, List.of(), alreadyPersistedCount,
                persistedItemCount, List.of());
    }

    /** Whether any generated item's persistence is deferred past this turn. */
    public boolean hasDeferredItems() {
        return !deferredItemIndexes.isEmpty();
    }

    /** Rejects an index that cannot name an item of a run with {@code itemCount} items. */
    public void assertIndexesWithin(int itemCount) {
        for (var index : runItemIndexes) assertWithin(index, itemCount, "runItemIndexes");
        for (var index : replaceRunItemIndexes) assertWithin(index, itemCount, "replaceRunItemIndexes");
        for (var index : deferredItemIndexes) assertWithin(index, itemCount, "deferredItemIndexes");
        if (persistedItemCount > itemCount) {
            throw new IllegalArgumentException("persistedItemCount exceeds the generated items");
        }
    }

    private static void assertWithin(int index, int itemCount, String field) {
        if (index >= itemCount) {
            throw new IllegalArgumentException(field + " names an item the run does not have");
        }
    }

    private static List<Integer> indexes(List<Integer> values, String field) {
        if (values == null) return List.of();
        for (var value : values) {
            if (value == null || value < 0) {
                throw new IllegalArgumentException(field + " must hold non-negative indexes");
            }
        }
        return List.copyOf(values);
    }
}
