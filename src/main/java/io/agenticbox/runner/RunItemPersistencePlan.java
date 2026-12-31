package io.agenticbox.runner;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Decides which run items a turn persists, mirroring {@code buildCanonicalRunItemPersistencePlan}
 * from {@code runner/blockedOutputPersistence.ts}.
 *
 * <p>The plan is expressed in item indexes, and it answers three questions at once: how far the
 * session already got, which items this turn still has to write, and which of them must wait. A
 * blocked turn keeps only its replay-safe effects and defers the rest; an accepted turn that
 * replaces previously blocked items has to rewrite the suffix that was left behind.</p>
 */
public record RunItemPersistencePlan(int alreadyPersistedCount,
                                     List<Integer> runItemsToPersist,
                                     List<Integer> runItemsToReplace,
                                     int processedRunItemCount,
                                     List<Integer> deferredRunItemIndexes,
                                     boolean useHistoryTransaction,
                                     String transactionKind) {

    public static final String TRANSACTION_BLOCKED_APPEND =
            io.agenticbox.state.PendingSessionHistoryTransaction.KIND_BLOCKED_APPEND;
    public static final String TRANSACTION_ACCEPTED_REPLACE =
            io.agenticbox.state.PendingSessionHistoryTransaction.KIND_ACCEPTED_REPLACE;

    /**
     * The snapshot a blocked turn left behind: the items from {@code startIndex} on, and how far
     * persistence had got when the snapshot was taken.
     *
     * @param startIndex the generated-item index the snapshot begins at
     * @param items the snapshot items, in generated-item order starting at {@code startIndex}
     */
    public record BlockedSnapshot(int startIndex, List<Model.Item> items,
                                  int alreadyPersistedCount) {
        public BlockedSnapshot {
            if (startIndex < 0 || alreadyPersistedCount < 0) {
                throw new IllegalArgumentException("Invalid blocked snapshot range");
            }
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public RunItemPersistencePlan {
        runItemsToPersist = List.copyOf(runItemsToPersist);
        runItemsToReplace = List.copyOf(runItemsToReplace);
        deferredRunItemIndexes = List.copyOf(deferredRunItemIndexes);
    }

    /**
     * Mirrors {@code buildCanonicalRunItemPersistencePlan}.
     *
     * @param items every run item of the turn
     * @param alreadyPersistedCount how many of them the session already holds
     * @param currentDeferredIndexes indexes a previous turn deferred past this point
     * @param outputBlocked whether the turn's final output is blocked by a guardrail
     * @param canUseHistoryTransactions whether the session records history transactions
     * @param blockedSnapshot the blocked turn's snapshot, when one exists
     */
    public static RunItemPersistencePlan build(List<Model.Item> items, int alreadyPersistedCount,
                                               Set<Integer> currentDeferredIndexes,
                                               boolean outputBlocked,
                                               boolean canUseHistoryTransactions,
                                               BlockedSnapshot blockedSnapshot) {
        var itemList = items == null ? List.<Model.Item>of() : items;
        var deferredIn = currentDeferredIndexes == null ? Set.<Integer>of() : currentDeferredIndexes;
        var newRunItemIndexes = new ArrayList<Integer>();
        for (int offset = 0; offset < Math.max(0, itemList.size() - alreadyPersistedCount); offset++) {
            newRunItemIndexes.add(alreadyPersistedCount + offset);
        }

        if (outputBlocked) {
            if (blockedSnapshot != null) {
                int snapshotPersistedCount = canUseHistoryTransactions
                        ? alreadyPersistedCount
                        : blockedSnapshot.alreadyPersistedCount();
                int persistedSnapshotItems = Math.max(0,
                        snapshotPersistedCount - blockedSnapshot.startIndex());
                var persist = new ArrayList<Integer>();
                for (int offset = persistedSnapshotItems; offset < blockedSnapshot.items().size();
                        offset++) {
                    persist.add(blockedSnapshot.startIndex() + offset);
                }
                return new RunItemPersistencePlan(snapshotPersistedCount, persist, List.of(),
                        newRunItemIndexes.size(), List.of(), canUseHistoryTransactions,
                        canUseHistoryTransactions ? TRANSACTION_BLOCKED_APPEND : null);
            }
            if (!canUseHistoryTransactions) {
                return new RunItemPersistencePlan(alreadyPersistedCount, List.of(), List.of(), 0,
                        List.of(), false, null);
            }
            var retained = BlockedOutputSelection.selectRunItemIndexesForBlockedOutput(itemList,
                    alreadyPersistedCount);
            if (retained.isEmpty()) {
                return new RunItemPersistencePlan(alreadyPersistedCount, List.of(), List.of(), 0,
                        List.of(), false, null);
            }
            var retainedSet = new LinkedHashSet<>(retained);
            var deferred = new TreeSet<Integer>(deferredIn);
            for (var index : newRunItemIndexes) {
                if (!retainedSet.contains(index)) deferred.add(index);
            }
            var keptDeferred = new ArrayList<Integer>();
            for (var index : deferred) {
                if (index < itemList.size()) keptDeferred.add(index);
            }
            return new RunItemPersistencePlan(alreadyPersistedCount, retained, List.of(),
                    newRunItemIndexes.size(), keptDeferred, true, TRANSACTION_BLOCKED_APPEND);
        }

        var deferredIndexes = new ArrayList<Integer>();
        for (var index : new TreeSet<>(deferredIn)) {
            if (index < itemList.size()) deferredIndexes.add(index);
        }
        if (deferredIndexes.isEmpty()) {
            var persist = new ArrayList<Integer>();
            for (int index = alreadyPersistedCount; index < itemList.size(); index++) {
                persist.add(index);
            }
            return new RunItemPersistencePlan(alreadyPersistedCount, persist, List.of(),
                    newRunItemIndexes.size(), List.of(), false, null);
        }
        if (!canUseHistoryTransactions) {
            throw new UserError(
                    "Cannot persist accepted output from this RunState because its blocked output was "
                            + "saved by a transaction-aware session. Resume with the same "
                            + "transaction-aware session.");
        }

        int firstDeferredIndex = deferredIndexes.get(0);
        var deferredSet = Set.copyOf(deferredIndexes);
        int processedEndIndex = Math.min(alreadyPersistedCount, itemList.size());
        var replace = new ArrayList<Integer>();
        for (int index = firstDeferredIndex; index < processedEndIndex; index++) {
            if (!deferredSet.contains(index)) replace.add(index);
        }
        int replacementStartIndex = firstDeferredIndex;
        if (replace.isEmpty()) {
            int anchorIndex = firstDeferredIndex - 1;
            if (anchorIndex < 0) {
                throw new UserError(
                        "Cannot persist accepted output because the blocked session suffix has no "
                                + "retained anchor.");
            }
            replace.add(anchorIndex);
            replacementStartIndex = anchorIndex;
        }
        var persist = new ArrayList<Integer>();
        for (int index = replacementStartIndex; index < itemList.size(); index++) {
            persist.add(index);
        }
        return new RunItemPersistencePlan(alreadyPersistedCount, persist, replace,
                newRunItemIndexes.size(), List.of(), true, TRANSACTION_ACCEPTED_REPLACE);
    }

    /** Whether this plan asks the session to apply a history transaction. */
    public boolean transactional() {
        return useHistoryTransaction && transactionKind != null;
    }
}
