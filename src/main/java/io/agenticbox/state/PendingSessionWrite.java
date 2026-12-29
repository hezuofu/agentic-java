package io.agenticbox.state;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.agenticbox.Model;
import java.util.List;
import java.util.Objects;

/**
 * A session append whose acknowledgement may have been lost.
 * Counts are indexes into the run's generated-item list, as in the TS schema.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "phase")
@JsonSubTypes({
        @JsonSubTypes.Type(value = PendingSessionWrite.Prepared.class, name = "prepared"),
        @JsonSubTypes.Type(value = PendingSessionWrite.AppendReady.class, name = "append_ready"),
        @JsonSubTypes.Type(value = PendingSessionWrite.CompactionPending.class, name = "compaction_pending")
})
public sealed interface PendingSessionWrite
        permits PendingSessionWrite.Prepared, PendingSessionWrite.AppendReady,
        PendingSessionWrite.CompactionPending {

    String sessionId();
    int alreadyPersistedCount();
    int persistedItemCount();
    String reasoningItemIdPolicy();
    TerminalToolFinalization terminalToolFinalization();

    record TerminalToolFinalization(String behavior, String selectedCallId,
                                    Integer selectedGeneratedItemIndex, String finalOutput) {
        public TerminalToolFinalization {
            if (behavior != null && behavior.isBlank()) throw new IllegalArgumentException("behavior must not be blank");
        }
    }

    record Prepared(String sessionId, int alreadyPersistedCount, int persistedItemCount,
                    String reasoningItemIdPolicy, List<Model.Item> beforeItems,
                    TerminalToolFinalization terminalToolFinalization) implements PendingSessionWrite {
        public Prepared {
            sessionId = Objects.requireNonNull(sessionId);
            beforeItems = List.copyOf(beforeItems);
            if (alreadyPersistedCount < 0 || persistedItemCount <= alreadyPersistedCount) {
                throw new IllegalArgumentException("Invalid persisted item range");
            }
        }
    }

    record AppendReady(String sessionId, int alreadyPersistedCount, int persistedItemCount,
                       String reasoningItemIdPolicy, List<Model.Item> beforeItems,
                       List<Model.Item> comparableAppendItems,
                       TerminalToolFinalization terminalToolFinalization) implements PendingSessionWrite {
        public AppendReady {
            sessionId = Objects.requireNonNull(sessionId);
            beforeItems = List.copyOf(beforeItems);
            comparableAppendItems = List.copyOf(comparableAppendItems);
            if (alreadyPersistedCount < 0 || persistedItemCount <= alreadyPersistedCount
                    || comparableAppendItems.size() != persistedItemCount - alreadyPersistedCount) {
                throw new IllegalArgumentException("Invalid persisted item range");
            }
        }
    }

    record CompactionPending(String sessionId, int alreadyPersistedCount, int persistedItemCount,
                             String reasoningItemIdPolicy,
                             TerminalToolFinalization terminalToolFinalization)
            implements PendingSessionWrite {
        public CompactionPending {
            sessionId = Objects.requireNonNull(sessionId);
            if (alreadyPersistedCount < 0 || persistedItemCount <= alreadyPersistedCount) {
                throw new IllegalArgumentException("Invalid persisted item range");
            }
        }
    }
}
