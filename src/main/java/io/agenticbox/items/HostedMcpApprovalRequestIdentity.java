package io.agenticbox.items;

/**
 * Identity metadata for a hosted MCP approval request, mirroring the exported
 * {@code HostedMcpApprovalRequestIdentity} type from {@code toolIdentity.ts}.
 *
 * <p>Each field is optional exactly as in TypeScript; absent values normalize to {@code null}
 * (empty strings are treated as absent, matching the {@code isNonEmptyString} guards).
 *
 * @param requestId  the approval request id (provider {@code id}, provider {@code itemId}, or
 *                   the raw item {@code id}).
 * @param serverLabel the hosted MCP server label.
 * @param toolName   the hosted MCP tool name.
 */
public record HostedMcpApprovalRequestIdentity(String requestId, String serverLabel, String toolName) {

    public HostedMcpApprovalRequestIdentity {
        requestId = normalize(requestId);
        serverLabel = normalize(serverLabel);
        toolName = normalize(toolName);
    }

    private static String normalize(String value) {
        return value == null || value.isEmpty() ? null : value;
    }
}
