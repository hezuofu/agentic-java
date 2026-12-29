package io.agenticbox.memory;

import io.agenticbox.Model;
import java.util.List;

/**
 * An atomic history change, mirroring {@code SessionHistoryTransaction} in
 * {@code packages/agentic/src/memory/session.ts}. Items are deep-cloned on
 * construction so stored transactions are snapshots.
 */
public sealed interface SessionHistoryTransaction permits SessionHistoryTransaction.AppendItems,
        SessionHistoryTransaction.ReplaceSuffix {

    /** Appends items to the end of the history. */
    record AppendItems(List<Model.Item> items) implements SessionHistoryTransaction {
        public AppendItems {
            items = MemoryItems.cloneItems(items);
        }

        @Override public List<Model.Item> items() {
            return MemoryItems.cloneItems(items);
        }
    }

    /** Replaces the trailing suffix when it still matches {@code expectedSuffix}. */
    record ReplaceSuffix(List<Model.Item> expectedSuffix, List<Model.Item> replacement)
            implements SessionHistoryTransaction {
        public ReplaceSuffix {
            expectedSuffix = MemoryItems.cloneItems(expectedSuffix);
            replacement = MemoryItems.cloneItems(replacement);
        }

        @Override public List<Model.Item> expectedSuffix() {
            return MemoryItems.cloneItems(expectedSuffix);
        }

        @Override public List<Model.Item> replacement() {
            return MemoryItems.cloneItems(replacement);
        }
    }
}
