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

    /**
     * The input view a resumed handoff was accepted with, as {@code handoffInput} records: the original
     * input plus the items generated under it, kept so a resumed side effect can replay the same input
     * instead of recomputing it from filtered history.
     */
    record HandoffInput(com.fasterxml.jackson.databind.JsonNode originalInput,
                        List<Model.Item> generatedItems) {
        public HandoffInput {
            generatedItems = generatedItems == null ? List.of() : List.copyOf(generatedItems);
        }
    }

    record Prepared(String sessionId, int alreadyPersistedCount, int persistedItemCount,
                    String reasoningItemIdPolicy, List<Model.Item> beforeItems,
                    TerminalToolFinalization terminalToolFinalization,
                    @com.fasterxml.jackson.annotation.JsonInclude(
                            com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                    HandoffInput handoffInput) implements PendingSessionWrite {
        /** A prepared write that carries no handoff input. */
        public Prepared(String sessionId, int alreadyPersistedCount, int persistedItemCount,
                        String reasoningItemIdPolicy, List<Model.Item> beforeItems,
                        TerminalToolFinalization terminalToolFinalization) {
            this(sessionId, alreadyPersistedCount, persistedItemCount, reasoningItemIdPolicy,
                    beforeItems, terminalToolFinalization, null);
        }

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
                             TerminalToolFinalization terminalToolFinalization,
                             @com.fasterxml.jackson.annotation.JsonInclude(
                                     com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                             HandoffInput handoffInput)
            implements PendingSessionWrite {
        /** A compaction that carries no handoff input. */
        public CompactionPending(String sessionId, int alreadyPersistedCount, int persistedItemCount,
                                 String reasoningItemIdPolicy,
                                 TerminalToolFinalization terminalToolFinalization) {
            this(sessionId, alreadyPersistedCount, persistedItemCount, reasoningItemIdPolicy,
                    terminalToolFinalization, null);
        }

        public CompactionPending {
            sessionId = Objects.requireNonNull(sessionId);
            if (alreadyPersistedCount < 0 || persistedItemCount <= alreadyPersistedCount) {
                throw new IllegalArgumentException("Invalid persisted item range");
            }
        }
    }
}
