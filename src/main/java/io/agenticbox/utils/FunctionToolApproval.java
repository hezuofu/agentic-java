package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.error.UserError;

/**
 * Approval-input copying mirroring {@code getFunctionToolApprovalInput} in
 * {@code src/utils/functionToolApproval.ts}.
 *
 * <p>The TypeScript helper copies plain data for approval so retained input is never exposed
 * and validation does not re-run on a second value. Tool inputs already arrive as detached
 * {@link JsonNode}s in this port, so the copy is a deep copy and the "unsupported non-plain
 * object" rejection cannot occur; the error type is kept for API parity.
 */
public final class FunctionToolApproval {
    private FunctionToolApproval() {}

    /** Returns a detached copy of plain normalized tool input. */
    public static JsonNode getFunctionToolApprovalInput(JsonNode value) {
        return value == null ? null : value.deepCopy();
    }

    /** Internal configuration failure that must not become a manual approval. */
    public static final class FunctionToolApprovalInputError extends UserError {
        public FunctionToolApprovalInputError() {
            super("Conditional tool approval requires copyable plain normalized input. "
                    + "Return plain data from the schema and resolve application objects inside execute.");
        }
    }
}
