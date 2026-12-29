package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Provider-data shapes from {@code types/providerData.ts}: hosted MCP tool definitions and the
 * hosted MCP approval/listing/call wire payloads.
 *
 * <p>These shapes serialize with snake_case keys to match the OpenAI Responses API wire format.
 */
public final class ProviderData {
    private ProviderData() {}

    /**
     * Approval callback invoked when a hosted MCP tool requires approval. Mirrors the TypeScript
     * {@code HostedMCPApprovalFunction}; the result carries {@code approve} and an optional
     * {@code reason}. {@code context} is the run context and {@code data} is the serialized
     * approval request item.
     */
    @FunctionalInterface
    public interface HostedMCPApprovalFunction {
        ApprovalResult apply(Object context, JsonNode data) throws Exception;

        record ApprovalResult(boolean approve, String reason) {}
    }

    /**
     * A hosted MCP tool definition ({@code type: 'mcp'}). The {@code on_approval} callback is a
     * runtime function and is not serialized to JSON.
     */
    public record HostedMCPTool(String serverLabel, String serverUrl, String connectorId, String authorization,
                                Map<String, String> headers, List<String> allowedCallers, JsonNode allowedTools,
                                Boolean deferLoading, String serverDescription, JsonNode requireApproval,
                                HostedMCPApprovalFunction onApproval) {
        public HostedMCPTool {
            serverLabel = Objects.requireNonNull(serverLabel, "serverLabel");
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            allowedCallers = allowedCallers == null ? List.of() : List.copyOf(allowedCallers);
            allowedTools = TypesJson.copy(allowedTools);
            requireApproval = TypesJson.copy(requireApproval);
        }

        public String type() {
            return "mcp";
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("server_label", serverLabel);
            TypesJson.putText(node, "server_url", serverUrl);
            TypesJson.putText(node, "connector_id", connectorId);
            TypesJson.putText(node, "authorization", authorization);
            if (headers != null && !headers.isEmpty()) {
                ObjectNode headersNode = node.putObject("headers");
                headers.forEach(headersNode::put);
            }
            if (allowedCallers != null && !allowedCallers.isEmpty()) {
                ArrayNode callersNode = node.putArray("allowed_callers");
                allowedCallers.forEach(callersNode::add);
            }
            TypesJson.putNode(node, "allowed_tools", allowedTools);
            if (deferLoading != null) {
                node.put("defer_loading", deferLoading);
            }
            TypesJson.putText(node, "server_description", serverDescription);
            TypesJson.putNode(node, "require_approval", requireApproval);
            return node;
        }

        public static HostedMCPTool fromJson(JsonNode node) {
            Map<String, String> headers = new LinkedHashMap<>();
            JsonNode headersNode = node.get("headers");
            if (headersNode != null && headersNode.isObject()) {
                headersNode.fields().forEachRemaining(entry ->
                        headers.put(entry.getKey(), entry.getValue().asText()));
            }
            List<String> allowedCallers = new ArrayList<>();
            JsonNode callersNode = node.get("allowed_callers");
            if (callersNode != null && callersNode.isArray()) {
                for (JsonNode caller : callersNode) {
                    allowedCallers.add(caller.asText());
                }
            }
            return new HostedMCPTool(TypesJson.requireText(node, "server_label"),
                    TypesJson.optText(node, "server_url"), TypesJson.optText(node, "connector_id"),
                    TypesJson.optText(node, "authorization"), headers, allowedCallers,
                    TypesJson.optNode(node, "allowed_tools"), node.path("defer_loading").isMissingNode() ? null : node.path("defer_loading").asBoolean(),
                    TypesJson.optText(node, "server_description"), TypesJson.optNode(node, "require_approval"), null);
        }

        /** Convenience: a hosted MCP server tool. */
        public static HostedMCPTool server(String serverLabel, String serverUrl) {
            return new HostedMCPTool(serverLabel, serverUrl, null, null, Map.of(), List.of(), null, null, null, null, null);
        }

        /** Convenience: an OpenAI Connector hosted MCP tool. */
        public static HostedMCPTool connector(String serverLabel, String connectorId) {
            return new HostedMCPTool(serverLabel, null, connectorId, null, Map.of(), List.of(), null, null, null, null, null);
        }
    }

    /** A tool listing returned by a hosted MCP server. */
    public record HostedMCPListTools(String id, String serverLabel, List<Tool> tools, String error) {
        public HostedMCPListTools {
            serverLabel = Objects.requireNonNull(serverLabel, "serverLabel");
            tools = tools == null ? List.of() : List.copyOf(tools);
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("id", id);
            node.put("server_label", serverLabel);
            ArrayNode toolsNode = node.putArray("tools");
            tools.forEach(tool -> toolsNode.add(tool.toJson()));
            TypesJson.putText(node, "error", error);
            return node;
        }

        public static HostedMCPListTools fromJson(JsonNode node) {
            List<Tool> tools = new ArrayList<>();
            JsonNode toolsNode = node.get("tools");
            if (toolsNode != null && toolsNode.isArray()) {
                for (JsonNode tool : toolsNode) {
                    tools.add(Tool.fromJson(tool));
                }
            }
            return new HostedMCPListTools(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "server_label"), tools, TypesJson.optText(node, "error"));
        }

        /** A single tool descriptor in a hosted MCP listing. */
        public record Tool(String name, JsonNode inputSchema, JsonNode annotations, String description) {
            public Tool {
                name = Objects.requireNonNull(name, "name");
                inputSchema = TypesJson.copy(inputSchema);
                annotations = TypesJson.copy(annotations);
            }

            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("name", name);
                TypesJson.putNode(node, "input_schema", inputSchema);
                TypesJson.putNode(node, "annotations", annotations);
                if (description != null) {
                    node.put("description", description);
                }
                return node;
            }

            public static Tool fromJson(JsonNode node) {
                return new Tool(TypesJson.requireText(node, "name"), TypesJson.optNode(node, "input_schema"),
                        TypesJson.optNode(node, "annotations"), TypesJson.optText(node, "description"));
            }
        }
    }

    /** A hosted MCP tool call payload. */
    public record HostedMCPCall(String id, String arguments, String name, String serverLabel,
                                String connectorId, JsonNode error) {
        public HostedMCPCall {
            id = Objects.requireNonNull(id, "id");
            arguments = arguments == null ? "" : arguments;
            name = Objects.requireNonNull(name, "name");
            serverLabel = Objects.requireNonNull(serverLabel, "serverLabel");
            error = TypesJson.copy(error);
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("id", id);
            node.put("arguments", arguments);
            node.put("name", name);
            node.put("server_label", serverLabel);
            TypesJson.putText(node, "connector_id", connectorId);
            TypesJson.putNode(node, "error", error);
            return node;
        }

        public static HostedMCPCall fromJson(JsonNode node) {
            return new HostedMCPCall(TypesJson.requireText(node, "id"), TypesJson.optText(node, "arguments"),
                    TypesJson.requireText(node, "name"), TypesJson.requireText(node, "server_label"),
                    TypesJson.optText(node, "connector_id"), TypesJson.optNode(node, "error"));
        }
    }

    /** A hosted MCP approval request payload. */
    public record HostedMCPApprovalRequest(String id, String name, String arguments, String serverLabel) {
        public HostedMCPApprovalRequest {
            id = Objects.requireNonNull(id, "id");
            name = Objects.requireNonNull(name, "name");
            arguments = arguments == null ? "" : arguments;
            serverLabel = Objects.requireNonNull(serverLabel, "serverLabel");
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("id", id);
            node.put("name", name);
            node.put("arguments", arguments);
            node.put("server_label", serverLabel);
            return node;
        }

        public static HostedMCPApprovalRequest fromJson(JsonNode node) {
            return new HostedMCPApprovalRequest(TypesJson.requireText(node, "id"),
                    TypesJson.requireText(node, "name"), TypesJson.optText(node, "arguments"),
                    TypesJson.requireText(node, "server_label"));
        }
    }

    /** A hosted MCP approval decision payload. */
    public record HostedMCPApprovalResponse(String id, boolean approve, String approvalRequestId, String reason) {
        public HostedMCPApprovalResponse {
            approvalRequestId = Objects.requireNonNull(approvalRequestId, "approvalRequestId");
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            TypesJson.putText(node, "id", id);
            node.put("approve", approve);
            node.put("approval_request_id", approvalRequestId);
            TypesJson.putText(node, "reason", reason);
            return node;
        }

        public static HostedMCPApprovalResponse fromJson(JsonNode node) {
            return new HostedMCPApprovalResponse(TypesJson.optText(node, "id"),
                    node.path("approve").asBoolean(), TypesJson.requireText(node, "approval_request_id"),
                    TypesJson.optText(node, "reason"));
        }
    }
}
