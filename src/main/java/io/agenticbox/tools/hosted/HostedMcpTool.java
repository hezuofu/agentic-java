package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.error.UserError;
import io.agenticbox.types.ProviderData;
import io.agenticbox.utils.McpApproval;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A hosted MCP tool that lets the model call a remote MCP server directly without a round trip
 * back to the application, mirroring {@code hostedMcpTool} in src/tool.ts.
 *
 * <p>The definition travels as {@code {type: 'hosted_tool', name: 'hosted_mcp', providerData}}
 * where the provider data carries the server connection ({@code server_url}, an OpenAI
 * {@code connector_id}, or a bare {@code server_label}), the optional tool filter and callers,
 * and the approval policy. {@code require_approval} is normalized exactly like the reference:
 * an absent policy or {@code "never"} sends {@code require_approval: "never"} and drops the
 * approval callback; {@code "always"} or an {@code always}/{@code never} filter object sends the
 * normalized policy and keeps the callback.</p>
 *
 * <p>The runner never executes this tool locally: the platform performs the MCP calls, and the
 * runner only answers {@code mcp_approval_request} items, either through the stored approval
 * decision, the {@link ProviderData.HostedMCPApprovalFunction onApproval} callback, or a
 * human-in-the-loop pause.</p>
 */
public record HostedMcpTool(ProviderData.HostedMCPTool data) implements HostedTool {

    /** The fixed public tool name, mirroring the reference's {@code name: 'hosted_mcp'}. */
    public static final String DEFAULT_NAME = "hosted_mcp";

    public HostedMcpTool {
        data = Objects.requireNonNull(data, "data");
    }

    @Override
    public String type() {
        return "hosted_tool";
    }

    @Override
    public String name() {
        return DEFAULT_NAME;
    }

    /** The approval callback, or {@code null} when the policy needs no local decision. */
    public ProviderData.HostedMCPApprovalFunction onApproval() {
        return data.onApproval();
    }

    /** A hosted MCP server tool with default approval behavior (no approval required). */
    public static HostedMcpTool server(String serverLabel, String serverUrl) {
        return builder().serverLabel(serverLabel).serverUrl(serverUrl).build();
    }

    /** An OpenAI Connector hosted MCP tool with default approval behavior. */
    public static HostedMcpTool connector(String serverLabel, String connectorId) {
        return builder().serverLabel(serverLabel).connectorId(connectorId).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Options for {@link #builder()}, mirroring the {@code hostedMcpTool} options object. */
    public static final class Builder {
        private String serverLabel;
        private String serverUrl;
        private String connectorId;
        private String authorization;
        private Map<String, String> headers;
        private List<ToolAllowedCaller> allowedCallers;
        private List<String> allowedTools;
        private Boolean deferLoading;
        private String serverDescription;
        private JsonNode requireApproval;
        private ProviderData.HostedMCPApprovalFunction onApproval;

        public Builder serverLabel(String value) { serverLabel = value; return this; }
        public Builder serverUrl(String value) { serverUrl = value; return this; }
        public Builder connectorId(String value) { connectorId = value; return this; }
        public Builder authorization(String value) { authorization = value; return this; }
        public Builder headers(Map<String, String> value) { headers = value; return this; }
        public Builder allowedCallers(List<ToolAllowedCaller> value) { allowedCallers = value; return this; }

        /** Narrows the tools the server exposes to the model, sent as {@code allowed_tools}. */
        public Builder allowedTools(List<String> value) { allowedTools = value; return this; }
        public Builder deferLoading(boolean value) { deferLoading = value; return this; }
        public Builder serverDescription(String value) { serverDescription = value; return this; }

        /**
         * Sets the approval policy: {@code "never"} (default), {@code "always"}, or a JSON object
         * with {@code always}/{@code never} filters ({@code tool_names}/{@code read_only}).
         * Normalized through {@link McpApproval#normalizeHostedMcpRequireApproval}.
         */
        public Builder requireApproval(JsonNode value) { requireApproval = value; return this; }

        /** Callback invoked for each {@code mcp_approval_request}; requires a non-{@code never} policy. */
        public Builder onApproval(ProviderData.HostedMCPApprovalFunction value) {
            onApproval = value;
            return this;
        }

        public HostedMcpTool build() {
            if (serverLabel == null || serverLabel.isBlank()) {
                throw new UserError("hostedMcpTool requires a non-empty serverLabel.");
            }
            McpApproval.RequireApproval normalized =
                    McpApproval.normalizeHostedMcpRequireApproval(requireApproval);
            boolean approvalRequired = !(normalized instanceof McpApproval.AlwaysNever never
                    && "never".equals(never.value()));
            if (!approvalRequired && onApproval != null) {
                // The reference's 'never' branch drops the callback: nothing can ever request it.
                onApproval = null;
            }
            JsonNode wireRequireApproval = approvalRequired
                    ? normalized.toJson()
                    : com.fasterxml.jackson.databind.node.TextNode.valueOf("never");
            List<String> callers = normalizeCallers();
            JsonNode allowedToolsFilter = allowedTools == null ? null
                    : allowedToolsFilter(allowedTools);
            ProviderData.HostedMCPTool data;
            if (serverUrl != null) {
                data = new ProviderData.HostedMCPTool(serverLabel, serverUrl, null, authorization,
                        headers, callers, allowedToolsFilter, deferLoading, serverDescription,
                        wireRequireApproval, onApproval);
            } else if (connectorId != null) {
                data = new ProviderData.HostedMCPTool(serverLabel, null, connectorId, authorization,
                        headers, callers, allowedToolsFilter, deferLoading, serverDescription,
                        wireRequireApproval, onApproval);
            } else {
                data = new ProviderData.HostedMCPTool(serverLabel, null, null, authorization,
                        headers, callers, allowedToolsFilter, deferLoading, serverDescription,
                        wireRequireApproval, onApproval);
            }
            return new HostedMcpTool(data);
        }

        private List<String> normalizeCallers() {
            if (allowedCallers == null) return List.of();
            List<ToolAllowedCaller> normalized =
                    ToolCallers.normalize(allowedCallers, DEFAULT_NAME);
            List<String> wires = new ArrayList<>(normalized.size());
            for (ToolAllowedCaller caller : normalized) {
                wires.add(caller.wireValue());
            }
            return wires;
        }

        private static JsonNode allowedToolsFilter(List<String> toolNames) {
            var node = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
            var names = node.putArray("tool_names");
            toolNames.forEach(names::add);
            return node;
        }
    }
}
