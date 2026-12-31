package io.agenticbox.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code test/tooling.test.ts}: defensive qualified/display names, tool-search
 * call id resolution (provider ids over top-level ids, camelCase keys, match/replacement
 * keys, execution mode) and the pending-queue consumption semantics.
 */
class ToolingTest {

    @Test
    void formatsQualifiedAndDisplayNamesDefensively() {
        assertNull(ToolIdentity.toolQualifiedName(null, "search"));
        assertEquals("search.lookup", ToolIdentity.toolQualifiedName("lookup", "search"));
        assertEquals("lookup", ToolIdentity.toolDisplayName("lookup", null));
        assertEquals("lookup", ToolIdentity.toolDisplayName("lookup", "lookup"));
        assertEquals("search.lookup", ToolIdentity.getToolCallDisplayName(Agent.json(
                java.util.Map.of("name", "lookup", "namespace", "search"))));
    }

    @Test
    void prefersProviderCallIdsOverTopLevelIds() {
        var value = Agent.json(java.util.Map.of(
                "id", "item-1",
                "call_id", "top-level",
                "providerData", java.util.Map.of("call_id", "provider-call-id")));

        assertEquals("provider-call-id", ToolSearch.getToolSearchProviderCallId(value));
        assertEquals("provider-call-id", ToolSearch.getToolSearchMatchKey(value));
        assertEquals("call:provider-call-id", ToolSearch.getToolSearchOutputReplacementKey(value));
    }

    @Test
    void supportsCamelCaseProviderIdsAndFallsBackToTheItemId() {
        assertEquals("provider-call-id", ToolSearch.getToolSearchProviderCallId(Agent.json(
                java.util.Map.of("providerData", java.util.Map.of("callId", "provider-call-id")))));
        assertEquals("item-2", ToolSearch.getToolSearchMatchKey(Agent.json(java.util.Map.of("id", "item-2"))));
        assertEquals("item:item-2",
                ToolSearch.getToolSearchOutputReplacementKey(Agent.json(java.util.Map.of("id", "item-2"))));
    }

    @Test
    void derivesExecutionModeFromTopLevelOrProviderData() {
        assertEquals("client", ToolSearch.getToolSearchExecution(Agent.json(java.util.Map.of("execution", "client"))));
        assertEquals("server", ToolSearch.getToolSearchExecution(Agent.json(
                java.util.Map.of("providerData", java.util.Map.of("execution", "server")))));
        assertTrue(ToolSearch.isClientToolSearchCall(Agent.json(java.util.Map.of("execution", "client"))));
        assertFalse(ToolSearch.shouldQueuePendingToolSearchCall(Agent.json(java.util.Map.of("execution", "server"))));
        assertTrue(ToolSearch.shouldQueuePendingToolSearchCall(Agent.json(java.util.Map.of())));
    }

    @Test
    void resolvesToolSearchCallIdsFromExplicitValuesOrFallbackGenerators() {
        assertEquals("call-123", ToolSearch.resolveToolSearchCallId(
                Agent.json(java.util.Map.of("callId", "call-123")), () -> "generated-id"));
        assertEquals("generated-id",
                ToolSearch.resolveToolSearchCallId(Agent.json(java.util.Map.of()), () -> "generated-id"));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ToolSearch.resolveToolSearchCallId(Agent.json(java.util.Map.of()), null));
        assertTrue(error.getMessage().startsWith("Tool search item is missing both call_id and id."));
    }

    @Test
    void consumesPendingIdsForClientSideItemsAndRemovesMatchedExplicitIds() {
        List<String> pendingCallIds = new ArrayList<>(Arrays.asList("pending-1", "pending-2"));

        assertEquals("pending-2", ToolSearch.takePendingToolSearchCallId(
                Agent.json(java.util.Map.of("providerData", java.util.Map.of("call_id", "pending-2"))),
                pendingCallIds, null));
        assertEquals(List.of("pending-1"), pendingCallIds);

        assertEquals("pending-1", ToolSearch.takePendingToolSearchCallId(
                Agent.json(java.util.Map.of("execution", "client")),
                pendingCallIds, () -> "generated-client-id"));
        assertEquals(List.of(), pendingCallIds);
    }

    @Test
    void usesExplicitOrGeneratedIdsForServerSideItemsWithoutConsumingTheQueue() {
        List<String> pendingCallIds = new ArrayList<>(List.of("pending-1"));

        assertEquals("server-item-id", ToolSearch.takePendingToolSearchCallId(
                Agent.json(java.util.Map.of("execution", "server", "id", "server-item-id")),
                pendingCallIds, () -> "generated-server-id"));
        assertEquals(List.of("pending-1"), pendingCallIds);

        assertEquals("pending-1", ToolSearch.takePendingToolSearchCallId(
                Agent.json(java.util.Map.of("execution", "client")),
                pendingCallIds, () -> "generated-client-id"));
        assertEquals("generated-client-id", ToolSearch.takePendingToolSearchCallId(
                Agent.json(java.util.Map.of("execution", "client")),
                new ArrayList<>(), () -> "generated-client-id"));
    }
}
