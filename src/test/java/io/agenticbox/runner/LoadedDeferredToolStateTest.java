package io.agenticbox.runner;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Model;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Pins the tool-search loading state in {@link LoadedDeferredToolState}, mirroring the reference's
 * {@code LoadedDeferredToolState}: a keyed output replaces the earlier one under the same replacement
 * key, history only restores discovery for the agent that recorded it, and discovered hosted MCP
 * servers seed the tool map unless the caller already configured that server.
 */
class LoadedDeferredToolStateTest {

    private static Model.Item searchOutput(String callId, List<Object> tools, String agentName) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "tool_search_output");
        if (callId != null) payload.put("callId", callId);
        payload.put("execution", "server");
        payload.put("tools", tools);
        if (agentName != null) payload.put("toolSearchAgentName", agentName);
        return new Model.Item(Model.Kind.OTHER, null, null, json(payload));
    }

    private static Map<String, Object> functionResult(String name) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", "function");
        result.put("name", name);
        return result;
    }

    private static Map<String, Object> mcpResult(String serverLabel) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("type", "mcp");
        result.put("server_label", serverLabel);
        return result;
    }

    private static Model.Item compaction() {
        return new Model.Item(Model.Kind.OTHER, null, null, json(Map.of("type", "compaction")));
    }

    @Test
    void aRecordedOutputLoadsTheNamesItCarries() {
        var state = LoadedDeferredToolState.empty();
        state.record(searchOutput("call-1", List.of(functionResult("publish")), null).data());

        assertEquals(Set.of("publish"), state.loadedToolNames());
        assertEquals(List.of(), state.anonymousToolSearchOutputs(),
                "an output with a call id is keyed by it, not stored anonymously");
        assertEquals(1, state.keyedToolSearchOutputsByKey().size());
    }

    @Test
    void aSecondOutputUnderTheSameKeyReplacesTheFirstOnesLoad() {
        var state = LoadedDeferredToolState.empty();
        state.record(searchOutput("call-1", List.of(functionResult("publish")), null).data());
        state.record(searchOutput("call-1", List.of(functionResult("archive")), null).data());

        assertEquals(Set.of("archive"), state.loadedToolNames(),
                "the replacement key keeps one output, and names are recomputed from what survives");
        assertEquals(1, state.keyedToolSearchOutputsByKey().size());
    }

    @Test
    void anOutputWithoutAKeyAccumulatesInsteadOfReplacing() {
        var state = LoadedDeferredToolState.empty();
        state.record(searchOutput(null, List.of(functionResult("publish")), null).data());
        state.record(searchOutput(null, List.of(functionResult("archive")), null).data());

        assertEquals(2, state.anonymousToolSearchOutputs().size());
        assertEquals(Set.of("publish", "archive"), state.loadedToolNames());
    }

    @Test
    void historyOnlyRestoresDiscoveryRecordedForTheRunningAgent() {
        var mine = searchOutput("call-1", List.of(functionResult("publish")), "scout");
        var theirs = searchOutput("call-2", List.of(functionResult("archive")), "reporter");
        var unowned = searchOutput("call-3", List.of(functionResult("translate")), null);

        var state = LoadedDeferredToolState.collectFromHistory(
                List.of(mine, theirs, unowned), "scout");

        assertEquals(Set.of("publish"), state.loadedToolNames(),
                "raw history carries no live owner, so only an unambiguous name match restores");
        assertEquals(Set.of(), LoadedDeferredToolState.collectFromHistory(List.of(mine), null)
                .loadedToolNames(), "an unnamed caller cannot claim any recorded discovery");
    }

    @Test
    void historyBeforeTheLatestCompactionDoesNotLoadAnything() {
        var dropped = searchOutput("call-1", List.of(functionResult("publish")), "scout");
        var kept = searchOutput("call-2", List.of(functionResult("archive")), "scout");

        var state = LoadedDeferredToolState.collectFromHistory(
                List.of(dropped, compaction(), kept), "scout");

        assertEquals(Set.of("archive"), state.loadedToolNames());
    }

    @Test
    void discoveredHostedMcpServersSeedTheToolMap() {
        var state = LoadedDeferredToolState.empty();
        state.record(searchOutput("call-1", List.of(mcpResult("github")), null).data());

        var seeded = state.hostedMcpTools(Set.of());

        assertEquals(Set.of("github"), seeded.keySet());
        assertEquals("github", seeded.get("github").serverLabel());
    }

    @Test
    void aConfiguredServerSurvivesDiscoveryWhenTheCallerProtectsIt() {
        var state = LoadedDeferredToolState.empty();
        state.record(searchOutput("call-1", List.of(mcpResult("github")), null).data());

        var configured = new LinkedHashMap<String, io.agenticbox.types.ProviderData.HostedMCPTool>();
        configured.put("github", new io.agenticbox.types.ProviderData.HostedMCPTool(
                "github", "https://api.example/mcp", null, null, Map.<String, String>of(),
                List.<String>of(), null, null, null, null, null));

        var protectedServer = state.hostedMcpTools(Set.of("github"), configured);
        assertEquals("https://api.example/mcp", protectedServer.get("github").serverUrl(),
                "a protected, already-configured server is not redefined by discovery");

        var discoveredWins = state.hostedMcpTools(Set.of(), configured);
        assertEquals(null, discoveredWins.get("github").serverUrl(),
                "unprotected, the discovered server replaces the configured one");
    }

    @Test
    void aDeferredToolIsLoadedByItsQualifiedOrBareName() {
        var bare = LoadedDeferredToolState.empty();
        bare.record(searchOutput("call-1", List.of(functionResult("publish")), null).data());

        assertTrue(bare.loads("publish", "publish", null), "the bare name is enough without a namespace");
        assertFalse(bare.loads("catalog.publish", "publish", "catalog"),
                "an explicit namespace needs the qualified name to have been recorded");

        var namespaced = LoadedDeferredToolState.empty();
        namespaced.record(searchOutput("call-1", List.of(Map.of(
                "type", "tool_reference", "functionName", "publish", "namespace", "catalog")),
                null).data());

        assertTrue(namespaced.loads("catalog.publish", "publish", "catalog"));
        assertFalse(namespaced.loads(null, "publish", "catalog"),
                "a namespaced discovery does not load an unrelated bare name");
    }

    @Test
    void anUnknownToolIsNeverLoaded() {
        var state = LoadedDeferredToolState.empty();
        assertFalse(state.loads("publish", "publish", null));
        assertFalse(state.loads(null, null, null));
    }

    @Test
    void recordedOutputsAreReadOnlyViews() {
        var state = LoadedDeferredToolState.empty();
        state.record(searchOutput("call-1", List.of(functionResult("publish")), null).data());

        org.junit.jupiter.api.Assertions.assertThrows(UnsupportedOperationException.class,
                () -> state.loadedToolNames().add("archive"));
        org.junit.jupiter.api.Assertions.assertThrows(UnsupportedOperationException.class,
                () -> state.anonymousToolSearchOutputs().add((ObjectNode) json(Map.of())));
    }
}
