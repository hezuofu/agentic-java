package io.agenticbox.memory;

import java.util.List;

/** Arguments for {@code applyHistoryMutations}, mirroring {@code SessionHistoryRewriteArgs}. */
public record SessionHistoryRewriteArgs(List<SessionHistoryMutation> mutations) {
    public SessionHistoryRewriteArgs {
        mutations = mutations == null ? List.of() : List.copyOf(mutations);
    }
}
