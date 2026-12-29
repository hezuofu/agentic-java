package io.agenticbox.memory;

import io.agenticbox.error.UserError;

/**
 * Arguments for {@code applyHistoryTransaction}, mirroring
 * {@code SessionHistoryTransactionArgs} in {@code packages/agentic/src/memory/session.ts}.
 *
 * <p>{@code operationId} is a non-empty identifier that remains stable when this
 * transaction is retried; reusing it with the same transaction is idempotent,
 * reusing it with a different transaction fails.</p>
 */
public record SessionHistoryTransactionArgs(String operationId, SessionHistoryTransaction transaction) {
    public SessionHistoryTransactionArgs {
        if (operationId == null || operationId.isBlank()) {
            throw new UserError("Session history transaction operationId must be a non-empty string.");
        }
        if (transaction == null) {
            throw new UserError("Session history transaction must be an object.");
        }
    }
}
