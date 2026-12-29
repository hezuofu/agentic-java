package io.agenticbox.sandbox.memory;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * One raw memory considered for phase two, mirroring {@code PhaseTwoSelectionItem} in
 * {@code memory/storage.ts}.
 */
public record MemorySelectionItem(
    String rolloutId,
    String updatedAt,
    String rolloutPath,
    String rolloutSummaryFile,
    String terminalState
) {

    /**
     * Which raw memories phase two sees, which of those were already selected last time, and which
     * previous selections dropped out.
     */
    public record PhaseTwoInputSelection(
        List<MemorySelectionItem> selected,
        Set<String> retainedRolloutIds,
        List<MemorySelectionItem> removed
    ) {

        public PhaseTwoInputSelection {
            selected = selected == null ? List.of() : List.copyOf(selected);
            retainedRolloutIds = retainedRolloutIds == null ? Set.of() : Set.copyOf(retainedRolloutIds);
            removed = removed == null ? List.of() : List.copyOf(removed);
        }

        public Set<String> selectedRolloutIds() {
            return selected.stream().map(MemorySelectionItem::rolloutId).collect(Collectors.toSet());
        }
    }
}
