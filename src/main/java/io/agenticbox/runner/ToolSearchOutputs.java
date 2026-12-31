package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.types.ProviderData;
import io.agenticbox.utils.ToolSearch;
import io.agenticbox.utils.ToolIdentity;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Reads what a {@code tool_search_output} actually loaded, mirroring
 * {@code addLoadedToolNamesFromToolSearchOutput}, {@code toolSearchOutputLoadsRetainedCall},
 * {@code toolSearchOutputLoadsHostedMcpTool} and
 * {@code isToolSearchDependentRetainedCall} from {@code runner/toolSearch.ts}.
 *
 * <p>A tool that only became callable because tool search loaded it cannot be replayed from history
 * alone: the call would name a tool the resumed run has never heard of. So a retained call is only
 * replayable once the search output that introduced it is retained too.</p>
 */
public final class ToolSearchOutputs {
    private ToolSearchOutputs() {
    }

    /** Mirrors {@code addLoadedToolNamesFromToolSearchOutput}. */
    public static void addLoadedToolNames(JsonNode toolSearchOutput, Set<String> loadedToolNames) {
        var tools = toolSearchOutput == null ? null : toolSearchOutput.get("tools");
        if (tools == null || !tools.isArray()) return;
        for (var tool : tools) collect(tool, loadedToolNames, null, true);
    }

    /** Mirrors {@code collectLoadedToolNamesFromSearchResult}. */
    private static void collect(JsonNode result, Set<String> names, String namespace,
                               boolean includeMcpDescriptors) {
        if (result == null || !result.isObject()) return;
        String type = text(result, "type");
        if ("tool_reference".equals(type)) {
            addName(names, text(result, "functionName"), textOr(result, "namespace", namespace));
            return;
        }
        if ("function".equals(type)) {
            addName(names, text(result, "name"), textOr(result, "namespace", namespace));
            return;
        }
        var mcp = hostedMcpProviderData(result);
        if (mcp != null) {
            if (includeMcpDescriptors) addName(names, mcp.serverLabel(), null);
            return;
        }
        if ("namespace".equals(type) && result.has("tools") && result.get("tools").isArray()) {
            var name = text(result, "name");
            String nestedNamespace = name != null && !name.isEmpty() ? name : namespace;
            for (var nested : result.get("tools")) {
                collect(nested, names, nestedNamespace, includeMcpDescriptors);
            }
        }
    }

    /** Mirrors {@code addLoadedToolName}. */
    private static void addName(Set<String> names, String name, String namespace) {
        if (name == null || name.isEmpty()) return;
        String explicit = namespace == null || namespace.isEmpty() ? null : namespace;
        var qualified = ToolIdentity.toolQualifiedName(name, explicit);
        if (qualified != null) names.add(qualified);
        if (explicit == null || explicit.equals(name)) names.add(name);
    }

    /** Mirrors {@code toolSearchOutputLoadsRetainedCall}. */
    public static boolean loadsRetainedCall(JsonNode output, JsonNode call) {
        var loaded = new LinkedHashSet<String>();
        addLoadedToolNames(output, loaded);
        String type = text(call, "type");
        if ("function_call".equals(type)) {
            var qualifiedName = ToolIdentity.toolQualifiedName(text(call, "name"),
                    text(call, "namespace"));
            if (qualifiedName != null && loaded.contains(qualifiedName)) return true;
            var name = text(call, "name");
            var namespace = text(call, "namespace");
            return name != null && (namespace == null || namespace.equals(name))
                    && loaded.contains(name);
        }
        var providerData = call.get("providerData");
        if (!"hosted_tool_call".equals(type) || providerData == null || !providerData.isObject()) {
            return false;
        }
        String providerType = text(providerData, "type");
        String serverLabel = text(providerData, "server_label");
        if (!("mcp_call".equals(providerType) || "mcp_list_tools".equals(providerType))
                || serverLabel == null) {
            return false;
        }
        return loadsHostedMcpTool(output, serverLabel, text(providerData, "name"));
    }

    /** Mirrors {@code toolSearchOutputLoadsHostedMcpTool}. */
    public static boolean loadsHostedMcpTool(JsonNode output, String serverLabel, String toolName) {
        var tools = output == null ? null : output.get("tools");
        if (tools != null && tools.isArray()) {
            for (var result : tools) {
                var providerData = hostedMcpProviderData(result);
                if (providerData != null && serverLabel.equals(providerData.serverLabel())) {
                    return true;
                }
            }
        }
        // Client search namespaces describe application functions, not hosted MCP tools.
        if (output == null || "client".equals(ToolSearch.getToolSearchExecution(output))
                || toolName == null) {
            return false;
        }
        var qualifiedName = ToolIdentity.toolQualifiedName(toolName, "mcp_" + serverLabel);
        var provenance = output.get("toolSearchMcpToolNames");
        boolean recorded = false;
        if (qualifiedName != null && provenance != null && provenance.isArray()) {
            for (var entry : provenance) {
                if (qualifiedName.equals(entry.asText())) {
                    recorded = true;
                    break;
                }
            }
        }
        // Missing provenance cannot be reconstructed from today's tool configuration, so the answer
        // is "not loaded" rather than a guess.
        if (!recorded) return false;
        var loaded = new LinkedHashSet<String>();
        addLoadedToolNames(output, loaded);
        return loaded.contains(qualifiedName);
    }

    /** Mirrors {@code isToolSearchDependentRetainedCall}. */
    public static boolean isToolSearchDependentRetainedCall(JsonNode call) {
        String type = text(call, "type");
        if ("function_call".equals(type)) return true;
        var providerData = call.get("providerData");
        if (!"hosted_tool_call".equals(type) || providerData == null || !providerData.isObject()) {
            return false;
        }
        String providerType = text(providerData, "type");
        return ("mcp_call".equals(providerType) || "mcp_list_tools".equals(providerType))
                && text(providerData, "server_label") != null;
    }

    /** Mirrors {@code getHostedMcpProviderDataFromSearchResult} on the {@code mcp} shape. */
    public static ProviderData.HostedMCPTool hostedMcpProviderData(JsonNode result) {
        if (result == null || !result.isObject()) return null;
        JsonNode candidate = result;
        if (!"hosted_tool".equals(text(result, "type"))) {
            if (!"mcp".equals(text(result, "type"))) return null;
        } else {
            candidate = result.get("providerData");
            if (candidate == null || !candidate.isObject()) return null;
        }
        if (!"mcp".equals(text(candidate, "type"))) return null;
        String serverLabel = text(candidate, "server_label");
        if (serverLabel == null || serverLabel.isEmpty()) return null;
        try {
            return ProviderData.HostedMCPTool.fromJson(candidate);
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null) return null;
        var value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        var value = text(node, field);
        return value != null ? value : fallback;
    }
}
