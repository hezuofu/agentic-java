package io.agenticbox.memory;

import io.agenticbox.Model;
import java.util.ArrayList;
import java.util.List;

/**
 * Applies persisted-history mutations, mirroring
 * {@code applySessionHistoryMutations} in
 * {@code packages/agentic/src/memory/historyMutations.ts}.
 */
public final class HistoryMutations {
    private HistoryMutations() {
    }

    /** Applies mutations to a deep-cloned item list and returns the new canonical list. */
    public static List<Model.Item> applySessionHistoryMutations(
            List<Model.Item> items, List<SessionHistoryMutation> mutations) {
        List<Model.Item> nextItems = MemoryItems.cloneItems(items);
        for (SessionHistoryMutation mutation : mutations) {
            if (mutation instanceof SessionHistoryMutation.ReplaceFunctionCall replace) {
                nextItems = applyReplaceFunctionCallMutation(nextItems, replace);
            }
        }
        return nextItems;
    }

    private static List<Model.Item> applyReplaceFunctionCallMutation(
            List<Model.Item> items, SessionHistoryMutation.ReplaceFunctionCall mutation) {
        Model.Item replacement = MemoryItems.cloneItem(mutation.replacement());
        List<Model.Item> next = new ArrayList<>(items.size());
        boolean keptReplacement = false;
        for (Model.Item item : items) {
            if (item.kind() == Model.Kind.TOOL_CALL && mutation.callId().equals(item.id())) {
                if (!keptReplacement) {
                    next.add(replacement);
                    keptReplacement = true;
                }
                continue;
            }
            next.add(item);
        }
        return List.copyOf(next);
    }
}
