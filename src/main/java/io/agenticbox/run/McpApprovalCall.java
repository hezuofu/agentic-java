package io.agenticbox.run;

/**
 * One pending local MCP approval binding. Mirrors the {@code McpApprovalCall} shape used by
 * {@code runContext.ts} ({@code { binding, liveDecision }}).
 *
 * @param binding      the opaque per-call binding token issued when the call was registered
 * @param liveDecision the decision recorded by the live approval UI, {@code null} while pending
 */
public record McpApprovalCall(String binding, Boolean liveDecision) {

    public McpApprovalCall {
        if (binding == null || binding.isEmpty()) {
            throw new IllegalArgumentException("binding must be a non-empty string");
        }
    }

    /** Returns a copy carrying a new live decision. */
    public McpApprovalCall withLiveDecision(Boolean decision) {
        return new McpApprovalCall(binding, decision);
    }
}
