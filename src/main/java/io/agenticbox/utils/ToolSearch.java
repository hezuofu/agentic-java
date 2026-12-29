package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.function.Supplier;

/**
 * Tool-search history helpers mirroring the functions re-exported from
 * {@code src/utils/toolSearch.ts} (implemented in {@code src/tooling.ts}).
 *
 * <p>Values are tool-search items / function-call items carrying an {@code id},
 * {@code call_id}/{@code callId}, an {@code execution} marker, and nested
 * {@code providerData}. All helpers are defensive: non-string or missing fields are treated
 * as absent, and provider-level ({@code providerData}) fields take precedence over
 * top-level ones for the call id and execution marker.
 */
public final class ToolSearch {
    private ToolSearch() {}

    /**
     * Returns the provider call id of an item, reading {@code providerData.call_id}/
     * {@code providerData.callId} first and then the top-level {@code call_id}/{@code callId}.
     */
    public static String getToolSearchProviderCallId(JsonNode value) {
        String fromProvider = firstText(providerData(value), "call_id", "callId");
        if (fromProvider != null) {
            return fromProvider;
        }
        return firstText(value, "call_id", "callId");
    }

    /**
     * Returns the match key: when an {@code id} is present the provider call id (if any) wins,
     * otherwise the provider call id alone.
     */
    public static String getToolSearchMatchKey(JsonNode value) {
        String id = text(value, "id");
        String providerCallId = getToolSearchProviderCallId(value);
        if (id != null) {
            return providerCallId != null ? providerCallId : id;
        }
        return providerCallId;
    }

    /** Returns the output-replacement key ({@code call:<callId>} or {@code item:<id>}). */
    public static String getToolSearchOutputReplacementKey(JsonNode value) {
        String providerCallId = getToolSearchProviderCallId(value);
        if (providerCallId != null) {
            return "call:" + providerCallId;
        }
        String id = text(value, "id");
        return id != null ? "item:" + id : null;
    }

    /** Returns the execution marker ({@code "client"} or {@code "server"}), or {@code null}. */
    public static String getToolSearchExecution(JsonNode value) {
        String execution = execution(text(value, "execution"));
        if (execution != null) {
            return execution;
        }
        return execution(text(providerData(value), "execution"));
    }

    /** Returns {@code true} when the item is a client-side tool-search call. */
    public static boolean isClientToolSearchCall(JsonNode value) {
        return "client".equals(getToolSearchExecution(value));
    }

    /** Returns {@code true} when the call should be queued (anything other than server execution). */
    public static boolean shouldQueuePendingToolSearchCall(JsonNode value) {
        return !"server".equals(getToolSearchExecution(value));
    }

    /**
     * Resolves the stable tool-search call id, generating one via {@code generateFallbackId}
     * when the item carries neither a call id nor an id. Without a fallback generator the call
     * is rejected, mirroring the TypeScript {@code Error}.
     */
    public static String resolveToolSearchCallId(JsonNode value, Supplier<String> generateFallbackId) {
        String explicitMatchKey = getToolSearchMatchKey(value);
        if (explicitMatchKey != null) {
            return explicitMatchKey;
        }
        if (generateFallbackId != null) {
            return generateFallbackId.get();
        }
        throw new IllegalArgumentException(
                "Tool search item is missing both call_id and id. Provide a fallback generator "
                        + "when resolving client-side tool_search history.");
    }

    /**
     * Resolves the pending call id, consuming it from {@code pendingCallIds} when the item
     * carries an explicit provider call id. Server-execution items resolve without queueing;
     * client-execution items fall back to the oldest pending id (or a generated fallback).
     */
    public static String takePendingToolSearchCallId(JsonNode value, List<String> pendingCallIds,
                                                     Supplier<String> generateFallbackId) {
        String explicitCallId = getToolSearchProviderCallId(value);
        if (explicitCallId != null) {
            int pendingIndex = pendingCallIds.indexOf(explicitCallId);
            if (pendingIndex >= 0) {
                pendingCallIds.remove(pendingIndex);
            }
            return explicitCallId;
        }

        if ("server".equals(getToolSearchExecution(value))) {
            return resolveToolSearchCallId(value, generateFallbackId);
        }

        if (pendingCallIds != null && !pendingCallIds.isEmpty()) {
            return pendingCallIds.remove(0);
        }
        return resolveToolSearchCallId(value, generateFallbackId);
    }

    private static JsonNode providerData(JsonNode value) {
        if (value == null) {
            return null;
        }
        JsonNode providerData = value.get("providerData");
        return providerData != null && providerData.isObject() ? providerData : null;
    }

    private static String execution(String value) {
        if ("client".equals(value) || "server".equals(value)) {
            return value;
        }
        return null;
    }

    private static String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value != null && value.isTextual() && !value.asText().isEmpty() ? value.asText() : null;
    }

    private static String firstText(JsonNode node, String first, String second) {
        if (node == null) {
            return null;
        }
        String value = text(node, first);
        return value != null ? value : text(node, second);
    }
}
