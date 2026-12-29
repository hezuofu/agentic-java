package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Hosted MCP approval-policy normalization mirroring {@code normalizeHostedMcpRequireApproval}
 * in {@code src/utils/mcpApproval.ts}.
 *
 * <p>The policy is either the string {@code "always"} or {@code "never"}, or an object with
 * optional {@code always}/{@code never} filters. Each filter is an object with a
 * {@code tool_names} array and/or a {@code read_only} flag; camelCase aliases
 * ({@code toolNames}/{@code readOnly}) are accepted and normalized to the snake_case wire keys.
 * A filter must include at least one of the two, and a tool name may not appear in both the
 * {@code always} and {@code never} filters.
 */
public final class McpApproval {
    private static final Set<String> POLICY_KEYS = Set.of("always", "never");
    private static final Set<String> TOOL_NAMES_KEYS = Set.of("toolNames", "tool_names");
    private static final Set<String> READ_ONLY_KEYS = Set.of("readOnly", "read_only");

    private static final Set<String> FILTER_KEYS;
    static {
        Set<String> keys = new HashSet<>();
        keys.addAll(TOOL_NAMES_KEYS);
        keys.addAll(READ_ONLY_KEYS);
        FILTER_KEYS = Set.copyOf(keys);
    }

    private McpApproval() {}

    /** A normalized approval filter (snake_case wire keys). */
    public record ApprovalFilter(List<String> toolNames, Boolean readOnly) {
        public ApprovalFilter {
            toolNames = toolNames == null ? List.of() : List.copyOf(toolNames);
        }

        /** Returns {@code true} when the filter contributes no constraint. */
        public boolean isEmpty() {
            return toolNames.isEmpty() && readOnly == null;
        }

        /** Serializes the filter using snake_case wire keys. */
        public ObjectNode toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            if (!toolNames.isEmpty()) {
                ArrayNode names = node.putArray("tool_names");
                toolNames.forEach(names::add);
            }
            if (readOnly != null) {
                node.put("read_only", readOnly);
            }
            return node;
        }
    }

    /** A normalized hosted MCP require-approval policy. */
    public sealed interface RequireApproval permits AlwaysNever, Filtered {
        /** Serializes the policy to its JSON wire representation. */
        JsonNode toJson();
    }

    /** The string policies {@code "always"} and {@code "never"}. */
    public record AlwaysNever(String value) implements RequireApproval {
        public AlwaysNever {
            if (!"always".equals(value) && !"never".equals(value)) {
                throw new IllegalArgumentException("value must be \"always\" or \"never\"");
            }
        }

        @Override
        public JsonNode toJson() {
            return JsonNodeFactory.instance.textNode(value);
        }
    }

    /** An object policy with optional {@code always}/{@code never} filters. */
    public record Filtered(ApprovalFilter always, ApprovalFilter never) implements RequireApproval {
        @Override
        public JsonNode toJson() {
            ObjectNode node = JsonNodeFactory.instance.objectNode();
            if (always != null) {
                node.set("always", always.toJson());
            }
            if (never != null) {
                node.set("never", never.toJson());
            }
            return node;
        }
    }

    /**
     * Validates and canonicalizes hosted MCP approval policy config, returning the normalized
     * policy and defaulting to {@code "never"} when the input is absent.
     *
     * @throws UserError on invalid input, mirroring the TypeScript {@code UserError}
     */
    public static RequireApproval normalizeHostedMcpRequireApproval(JsonNode requireApproval) {
        if (requireApproval == null || requireApproval.isNull() || requireApproval.isMissingNode()) {
            return new AlwaysNever("never");
        }

        if (requireApproval.isTextual()) {
            String text = requireApproval.asText();
            if ("always".equals(text) || "never".equals(text)) {
                return new AlwaysNever(text);
            }
            throw invalidRequireApproval(
                    "string value must be \"always\" or \"never\", got \"" + text + "\".");
        }

        if (!requireApproval.isObject()) {
            throw invalidRequireApproval(
                    "value must be \"always\", \"never\", or an object with always/never filters.");
        }

        if (requireApproval.size() == 0) {
            throw invalidRequireApproval("object value must include at least one of always or never.");
        }

        var fields = requireApproval.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            if (!POLICY_KEYS.contains(entry.getKey())) {
                throw invalidRequireApproval(
                        "object value has unsupported key \"" + entry.getKey() + "\".");
            }
        }

        ApprovalFilter always = requireApproval.has("always")
                ? normalizeApprovalFilter(requireApproval.get("always"), "always")
                : null;
        ApprovalFilter never = requireApproval.has("never")
                ? normalizeApprovalFilter(requireApproval.get("never"), "never")
                : null;

        String overlap = findOverlappingToolName(always, never);
        if (overlap != null) {
            throw invalidRequireApproval(
                    "tool \"" + overlap + "\" cannot be listed in both always and never.");
        }

        return new Filtered(always, never);
    }

    /**
     * Convenience overload returning the normalized policy directly as its JSON wire
     * representation (the shape {@code HostedMCPTool.requireApproval} stores).
     */
    public static JsonNode normalizeHostedMcpRequireApprovalToJson(JsonNode requireApproval) {
        return normalizeHostedMcpRequireApproval(requireApproval).toJson();
    }

    private static ApprovalFilter normalizeApprovalFilter(JsonNode value, String path) {
        if (value == null || !value.isObject()) {
            throw invalidRequireApproval(
                    path + " must be an object with toolNames or readOnly.");
        }

        var fields = value.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            if (!FILTER_KEYS.contains(entry.getKey())) {
                throw invalidRequireApproval(
                        path + " has unsupported key \"" + entry.getKey() + "\".");
            }
        }

        if (value.has("toolNames") && value.has("tool_names")) {
            throw invalidRequireApproval(
                    path + " must not specify both toolNames and tool_names.");
        }
        if (value.has("readOnly") && value.has("read_only")) {
            throw invalidRequireApproval(
                    path + " must not specify both readOnly and read_only.");
        }

        boolean hasToolNames = value.has("toolNames") || value.has("tool_names");
        JsonNode toolNamesNode = value.has("toolNames") ? value.get("toolNames") : value.get("tool_names");
        List<String> toolNames = List.of();
        if (hasToolNames) {
            if (toolNamesNode == null || !toolNamesNode.isArray()) {
                throw invalidRequireApproval(path + ".toolNames must be an array.");
            }
            ArrayList<String> names = new ArrayList<>();
            for (JsonNode name : toolNamesNode) {
                if (!name.isTextual() || name.asText().isEmpty()) {
                    throw invalidRequireApproval(
                            path + ".toolNames must contain only non-empty strings.");
                }
                names.add(name.asText());
            }
            toolNames = List.copyOf(names);
        }

        boolean hasReadOnly = value.has("readOnly") || value.has("read_only");
        JsonNode readOnlyNode = value.has("readOnly") ? value.get("readOnly") : value.get("read_only");
        Boolean readOnly = null;
        if (hasReadOnly) {
            if (readOnlyNode == null || !readOnlyNode.isBoolean()) {
                throw invalidRequireApproval(path + ".readOnly must be a boolean.");
            }
            readOnly = readOnlyNode.asBoolean();
        }

        if (toolNames.isEmpty() && readOnly == null) {
            throw invalidRequireApproval(path + " must include toolNames or readOnly.");
        }

        return new ApprovalFilter(toolNames, readOnly);
    }

    private static String findOverlappingToolName(ApprovalFilter always, ApprovalFilter never) {
        if (always == null || never == null
                || always.toolNames().isEmpty() || never.toolNames().isEmpty()) {
            return null;
        }
        for (String name : always.toolNames()) {
            if (never.toolNames().contains(name)) {
                return name;
            }
        }
        return null;
    }

    private static UserError invalidRequireApproval(String message) {
        return new UserError("Invalid hosted MCP requireApproval: " + message);
    }
}
