package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import io.agenticbox.types.ProviderData;
import io.agenticbox.utils.ToolSearch;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What {@code tool_search} has loaded so far for one agent, mirroring
 * {@code LoadedDeferredToolState} plus {@code recordLoadedToolSearchOutput},
 * {@code refreshLoadedDeferredToolNames}, {@code collectLoadedDeferredToolStateFromHistory} and
 * {@code seedHostedMcpToolsFromLoadedDeferredToolState} in {@code runner/modelOutputs.ts}.
 *
 * <p>A deferred function tool may only run once a search output loaded it, so the state keeps two
 * views of the same evidence: the concrete outputs (keyed where the protocol gives a replacement key,
 * anonymous otherwise) for replay, and the flattened set of names those outputs loaded.</p>
 */
public final class LoadedDeferredToolState {

    private final Map<String, JsonNode> keyedToolSearchOutputsByKey = new LinkedHashMap<>();
    private final List<JsonNode> anonymousToolSearchOutputs = new ArrayList<>();
    private final Set<String> loadedToolNames = new LinkedHashSet<>();

    private LoadedDeferredToolState() {
    }

    /** An empty state, as the reference builds before replaying history. */
    public static LoadedDeferredToolState empty() {
        return new LoadedDeferredToolState();
    }

    /**
     * Replays stored history into a fresh state. Mirrors
     * {@code collectLoadedDeferredToolStateFromHistory}: earlier compactions are dropped, and a raw
     * history output is only trusted when it records this run's own agent name, because history
     * carries no live owner to compare against.
     */
    public static LoadedDeferredToolState collectFromHistory(List<Model.Item> items, String agentName) {
        LoadedDeferredToolState state = new LoadedDeferredToolState();
        for (Model.Item item : AgentInputItems.trimToLatestCompaction(items == null ? List.of() : items)) {
            JsonNode rawItem = item == null ? null : ItemBridge.protocolJson(item);
            if (rawItem == null || !"tool_search_output".equals(text(rawItem, "type"))) continue;
            String recordedAgentName = text(rawItem, "toolSearchAgentName");
            if (agentName == null || !agentName.equals(recordedAgentName)) continue;
            state.record(rawItem);
        }
        return state;
    }

    /**
     * Records one loaded search output. Mirrors {@code recordLoadedToolSearchOutput}: a keyed output
     * replaces the earlier one under the same replacement key, and names are recomputed afterwards so
     * a replaced output cannot keep loading what it no longer describes.
     */
    public void record(JsonNode toolSearchOutput) {
        if (toolSearchOutput == null) return;
        String replacementKey = ToolSearch.getToolSearchOutputReplacementKey(toolSearchOutput);
        if (replacementKey != null) {
            keyedToolSearchOutputsByKey.put(replacementKey, toolSearchOutput);
        } else {
            anonymousToolSearchOutputs.add(toolSearchOutput);
        }
        refresh();
    }

    /** Mirrors {@code refreshLoadedDeferredToolNames}. */
    public void refresh() {
        loadedToolNames.clear();
        for (JsonNode output : keyedToolSearchOutputsByKey.values()) {
            ToolSearchOutputs.addLoadedToolNames(output, loadedToolNames);
        }
        for (JsonNode output : anonymousToolSearchOutputs) {
            ToolSearchOutputs.addLoadedToolNames(output, loadedToolNames);
        }
    }

    /** The tools loaded so far, read-only. */
    public Set<String> loadedToolNames() {
        return Collections.unmodifiableSet(loadedToolNames);
    }

    /**
     * The name test from {@code checkDeferredFunctionToolLoaded}: a deferred tool is loaded when its
     * qualified name was discovered, or when it lives outside an explicit namespace (or its namespace
     * is just its own name) and its bare name was. Callers decide what an unloaded deferred call means.
     */
    public boolean loads(String qualifiedName, String plainName, String explicitNamespace) {
        if (qualifiedName != null && loadedToolNames.contains(qualifiedName)) return true;
        boolean bareNameCounts = explicitNamespace == null || explicitNamespace.equals(plainName);
        return bareNameCounts && plainName != null && loadedToolNames.contains(plainName);
    }

    /** Recorded outputs keyed by replacement key, read-only and in insertion order. */
    public Map<String, JsonNode> keyedToolSearchOutputsByKey() {
        return Collections.unmodifiableMap(keyedToolSearchOutputsByKey);
    }

    /** Recorded outputs without a replacement key, read-only. */
    public List<JsonNode> anonymousToolSearchOutputs() {
        return Collections.unmodifiableList(anonymousToolSearchOutputs);
    }

    /**
     * Registers the hosted MCP servers this state discovered. Mirrors
     * {@code seedHostedMcpToolsFromLoadedDeferredToolState} with
     * {@code addHostedMcpToolsFromToolSearchOutput}: a server the caller already configured is kept as
     * it is, unless the caller asks for discovery to win.
     */
    public Map<String, ProviderData.HostedMCPTool> hostedMcpTools(
            Set<String> preserveExistingServerLabels) {
        return hostedMcpTools(preserveExistingServerLabels, Map.of());
    }

    /**
     * Registers discovered hosted MCP servers into {@code existing}, keeping any server label in
     * {@code preserveExistingServerLabels} that {@code existing} already defines.
     */
    public Map<String, ProviderData.HostedMCPTool> hostedMcpTools(
            Set<String> preserveExistingServerLabels,
            Map<String, ProviderData.HostedMCPTool> existing) {
        Map<String, ProviderData.HostedMCPTool> seeds = new LinkedHashMap<>(existing);
        for (JsonNode output : keyedToolSearchOutputsByKey.values()) {
            seedHostedMcpTools(output, seeds, preserveExistingServerLabels);
        }
        for (JsonNode output : anonymousToolSearchOutputs) {
            seedHostedMcpTools(output, seeds, preserveExistingServerLabels);
        }
        return seeds;
    }

    private static void seedHostedMcpTools(JsonNode output,
                                           Map<String, ProviderData.HostedMCPTool> seeds,
                                           Set<String> preserveExistingServerLabels) {
        JsonNode tools = output == null ? null : output.get("tools");
        if (tools == null || !tools.isArray()) return;
        for (JsonNode tool : tools) {
            ProviderData.HostedMCPTool providerData = ToolSearchOutputs.hostedMcpProviderData(tool);
            if (providerData == null) continue;
            String serverLabel = providerData.serverLabel();
            if (preserveExistingServerLabels != null
                    && preserveExistingServerLabels.contains(serverLabel)
                    && seeds.containsKey(serverLabel)) {
                continue;
            }
            seeds.put(serverLabel, providerData);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }
}
