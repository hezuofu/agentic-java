package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Tool name/namespace identity helpers mirroring the exports re-exported from
 * {@code src/utils/index.ts} ({@code matchesFunctionToolName}, {@code toolQualifiedName},
 * {@code getToolCallDisplayName}, {@code getFunctionToolDisplayName}).
 *
 * <p>The TypeScript namespace metadata is carried on tool objects via a symbol; the JVM port
 * exposes {@code name}/{@code namespace} as plain parameters or reads them from a
 * {@link JsonNode} tool call ({@code name}/{@code namespace} fields). A namespace equal to the
 * tool name is treated as "display as bare name" exactly as in TypeScript.
 */
public final class ToolIdentity {
    private ToolIdentity() {}

    /** Returns {@code namespace.name} when a non-empty namespace is present, else {@code name}. */
    public static String toolQualifiedName(String name, String namespace) {
        if (!isNonEmpty(name)) {
            return null;
        }
        if (isNonEmpty(namespace)) {
            return namespace + "." + name;
        }
        return name;
    }

    /**
     * Returns {@code name}, or {@code namespace.name} only when the namespace is present and
     * differs from the name.
     */
    public static String toolDisplayName(String name, String namespace) {
        if (!isNonEmpty(name)) {
            return null;
        }
        if (!isNonEmpty(namespace) || namespace.equals(name)) {
            return name;
        }
        return namespace + "." + name;
    }

    /** Returns the display name of a tool call item (reads {@code name}/{@code namespace}). */
    public static String getToolCallDisplayName(JsonNode toolCall) {
        if (toolCall == null) {
            return null;
        }
        return toolDisplayName(text(toolCall, "name"), text(toolCall, "namespace"));
    }

    /** Returns the display name of a function tool ({@code name}/{@code namespace}). */
    public static String getFunctionToolDisplayName(String name, String namespace) {
        return toolDisplayName(name, namespace);
    }

    /** Returns whether the tool's bare or qualified name equals {@code candidate}. */
    public static boolean matchesFunctionToolName(String toolName, String namespace, String candidate) {
        if (!isNonEmpty(candidate)) {
            return false;
        }
        if (candidate.equals(toolName)) {
            return true;
        }
        return candidate.equals(toolQualifiedName(toolName, namespace));
    }

    /** Overload reading the tool call's {@code name}/{@code namespace} fields. */
    public static boolean matchesFunctionToolName(JsonNode tool, String candidate) {
        if (tool == null) {
            return false;
        }
        return matchesFunctionToolName(text(tool, "name"), text(tool, "namespace"), candidate);
    }

    private static boolean isNonEmpty(String value) {
        return value != null && !value.isEmpty();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() && !value.asText().isEmpty() ? value.asText() : null;
    }
}
