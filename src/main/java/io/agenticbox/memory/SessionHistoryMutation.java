package io.agenticbox.memory;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;

/**
 * A mutation applied to persisted session history, mirroring
 * {@code SessionHistoryMutation} in {@code packages/agentic/src/memory/session.ts}.
 */
public sealed interface SessionHistoryMutation permits SessionHistoryMutation.ReplaceFunctionCall {

    /**
     * Replaces a {@code function_call} item with the given call ID by a
     * {@link Model.Kind#TOOL_CALL} replacement, keeping only the first matching
     * position.
     */
    record ReplaceFunctionCall(String callId, Model.Item replacement) implements SessionHistoryMutation {
        public ReplaceFunctionCall {
            if (callId == null || callId.isBlank()) {
                throw new UserError("Call ID required");
            }
            if (replacement == null || replacement.kind() != Model.Kind.TOOL_CALL) {
                throw new UserError("Replacement must be a function call");
            }
        }
    }
}
