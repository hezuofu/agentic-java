package io.agenticbox.items;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import io.agenticbox.utils.ToolIdentity;
import java.util.List;

/**
 * Package-private helpers shared by the run-item wrappers. Keeps the JSON/protocol
 * conversions self-contained inside {@code io.agenticbox.items} so the wrapper layer does not
 * depend on runner-internal identity code.
 *
 * <p>All helpers mirror functions in {@code items.ts} or the pieces of {@code toolIdentity.ts}
 * that {@code items.ts} imports ({@code getFunctionToolStateKeyForCall},
 * {@code getHostedMcpApprovalRequestIdentity}, {@code getToolCallQualifiedName}).
 */
final class ItemSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ItemSupport() {}

    /** The serializable agent summary {@code {name}} mirroring {@code Agent.toJSON()}. */
    static ObjectNode agentJson(Agent agent) {
        ObjectNode node = MAPPER.createObjectNode();
        if (agent != null) {
            node.put("name", agent.name());
        }
        return node;
    }

    /**
     * Mirrors {@code getStringProperty}: reads a string field from a protocol item's JSON
     * representation, returning {@code null} when the field is missing or not a string.
     */
    static String getStringProperty(ModelItem item, String key) {
        if (item == null) {
            return null;
        }
        JsonNode node = item.toJson();
        JsonNode value = node.get(key);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    static boolean isNonEmpty(String value) {
        return value != null && !value.isEmpty();
    }

    /** Mirrors {@code getToolCallName}: non-empty {@code name} or {@code null}. */
    static String getToolCallName(ModelItem item) {
        String name = getStringProperty(item, "name");
        return isNonEmpty(name) ? name : null;
    }

    /** Mirrors {@code getToolCallNamespace}: non-empty {@code namespace} or {@code null}. */
    static String getToolCallNamespace(ModelItem item) {
        String namespace = getStringProperty(item, "namespace");
        return isNonEmpty(namespace) ? namespace : null;
    }

    /** Mirrors {@code getToolCallQualifiedName}: {@code namespace.name} or the bare name. */
    static String getToolCallQualifiedName(ModelItem item) {
        return ToolIdentity.toolQualifiedName(getToolCallName(item), getToolCallNamespace(item));
    }

    /** Mirrors {@code getFunctionToolStateKeyForCall} (no fallback name). */
    static String getFunctionToolStateKeyForCall(ModelItem item) {
        return getFunctionToolLookupKey(getToolCallName(item), getToolCallNamespace(item));
    }

    /** Mirrors {@code getFunctionToolLookupKey}; the key is {@code JSON.stringify([...])}. */
    static String getFunctionToolLookupKey(String name, String namespace) {
        if (!isNonEmpty(name)) {
            return null;
        }
        if (isNonEmpty(namespace) && namespace.equals(name)) {
            return encodeLookupKey(List.of("deferred_top_level", name));
        }
        if (isNonEmpty(namespace)) {
            return encodeLookupKey(List.of("namespaced", namespace, name));
        }
        return encodeLookupKey(List.of("bare", name));
    }

    static String encodeLookupKey(List<String> parts) {
        try {
            return MAPPER.writeValueAsString(parts);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to encode function tool lookup key", e);
        }
    }

    /**
     * Mirrors {@code getHostedMcpApprovalRequestIdentity} from {@code toolIdentity.ts}.
     * Returns {@code null} when the item is not a hosted tool call carrying an MCP approval
     * request.
     */
    static HostedMcpApprovalRequestIdentity getHostedMcpApprovalRequestIdentity(ModelItem value) {
        if (value == null || !"hosted_tool_call".equals(value.type())) {
            return null;
        }
        JsonNode providerData = value.providerData();
        if (providerData == null || !providerData.isObject()) {
            return null;
        }
        String providerDataType = optText(providerData, "type");
        if (providerDataType != null && !"mcp_approval_request".equals(providerDataType)) {
            return null;
        }
        String serverLabel = optText(providerData, "server_label");
        String serverLabelCamel = optText(providerData, "serverLabel");
        String itemId = optText(providerData, "itemId");
        if (providerDataType == null
                && !isNonEmpty(serverLabel)
                && !(isNonEmpty(serverLabelCamel) && isNonEmpty(itemId))) {
            return null;
        }

        String requestId = firstNonEmpty(optText(providerData, "id"), itemId, value.id());
        String serverLabelValue = isNonEmpty(serverLabel) ? serverLabel : serverLabelCamel;
        String toolName = null;
        String providerToolName = optText(providerData, "name");
        if (isNonEmpty(providerToolName)) {
            toolName = providerToolName;
        } else {
            String rawToolName = getStringProperty(value, "name");
            if (isNonEmpty(rawToolName) && !"mcp_approval_request".equals(rawToolName)) {
                toolName = rawToolName;
            }
        }
        if (serverLabelValue == null && toolName == null) {
            return null;
        }
        return new HostedMcpApprovalRequestIdentity(requestId, serverLabelValue, toolName);
    }

    // ---------------------------------------------------------------------
    // JSON helpers
    // ---------------------------------------------------------------------

    static String firstNonEmpty(String... candidates) {
        for (String candidate : candidates) {
            if (isNonEmpty(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** Reads a required textual field; missing/null/non-text throws. */
    static String requireText(JsonNode node, String field) {
        String value = optText(node, field);
        if (value == null) {
            throw new IllegalArgumentException("Missing required string field: " + field);
        }
        return value;
    }

    /** Reads an optional textual field; missing/null returns {@code null}; non-text throws. */
    static String optText(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("Field must be a string: " + field);
        }
        return value.textValue();
    }

    /** Reads an optional node verbatim (deep-copied); missing/null returns {@code null}. */
    static JsonNode optNode(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.deepCopy();
    }

    /** Puts an optional string; omitted when {@code null}. */
    static void putText(ObjectNode target, String field, String value) {
        if (value != null) {
            target.put(field, value);
        }
    }

    /** Puts an optional node (deep-copied); omitted when {@code null}. */
    static void putNode(ObjectNode target, String field, JsonNode value) {
        if (value != null) {
            target.set(field, value.deepCopy());
        }
    }

    /** Reconstructs a protocol item from its serialized JSON, or {@code null} when absent. */
    static ModelItem protocolItem(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        return ModelItem.fromJson(node);
    }

    /** Reads the optional {@code agent} JSON (a {@code {name}} object) into a bare agent. */
    static Agent agentFromJson(JsonNode node) {
        String name = optText(node, "name");
        return name == null ? null : Agent.builder(name).build();
    }
}
