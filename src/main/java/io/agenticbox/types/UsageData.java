package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Aggregate usage data for a model response. Mirrors the TypeScript {@code UsageData} schema
 * from {@code types/protocol.ts}. Token detail fields accept either a single detail object or an
 * array of detail objects (TypeScript {@code TokenDetails | TokenDetails[]}).
 */
public record UsageData(Long requests, long inputTokens, long outputTokens, Long totalTokens,
                        JsonNode inputTokensDetails, JsonNode outputTokensDetails,
                        List<RequestUsageData> requestUsageEntries) {

    public UsageData {
        if (inputTokens < 0 || outputTokens < 0 || totalTokens != null && totalTokens < 0) {
            throw new IllegalArgumentException("Negative usage");
        }
        inputTokensDetails = TypesJson.copy(inputTokensDetails);
        outputTokensDetails = TypesJson.copy(outputTokensDetails);
        requestUsageEntries = requestUsageEntries == null ? List.of() : List.copyOf(requestUsageEntries);
    }

    public UsageData(long inputTokens, long outputTokens) {
        this(null, inputTokens, outputTokens, null, null, null, List.of());
    }

    public UsageData(long inputTokens, long outputTokens, long totalTokens) {
        this(null, inputTokens, outputTokens, totalTokens, null, null, List.of());
    }

    public ObjectNode toJson() {
        ObjectNode node = TypesJson.object();
        if (requests != null) {
            node.put("requests", requests);
        }
        node.put("inputTokens", inputTokens);
        node.put("outputTokens", outputTokens);
        node.put("totalTokens", totalTokens == null ? inputTokens + outputTokens : totalTokens);
        TypesJson.putNode(node, "inputTokensDetails", inputTokensDetails);
        TypesJson.putNode(node, "outputTokensDetails", outputTokensDetails);
        if (requestUsageEntries != null && !requestUsageEntries.isEmpty()) {
            ArrayNode entriesNode = node.putArray("requestUsageEntries");
            requestUsageEntries.forEach(entry -> entriesNode.add(entry.toJson()));
        }
        return node;
    }

    public static UsageData fromJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return new UsageData(0, 0);
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("UsageData must be a JSON object");
        }
        Long requests = optionalNumber(node, "requests");
        long input = requiredNumber(node, "inputTokens");
        long output = requiredNumber(node, "outputTokens");
        Long total = optionalNumber(node, "totalTokens");
        JsonNode inputDetails = TypesJson.optNode(node, "inputTokensDetails");
        JsonNode outputDetails = TypesJson.optNode(node, "outputTokensDetails");
        List<RequestUsageData> entries = new ArrayList<>();
        JsonNode entriesNode = node.get("requestUsageEntries");
        if (entriesNode != null && entriesNode.isArray()) {
            for (JsonNode entry : entriesNode) {
                entries.add(RequestUsageData.fromJson(entry));
            }
        }
        return new UsageData(requests, input, output, total, inputDetails, outputDetails, entries);
    }

    private static Long optionalNumber(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isNumber()) {
            throw new IllegalArgumentException("Field must be numeric: " + name);
        }
        return value.longValue();
    }

    private static long requiredNumber(JsonNode node, String name) {
        Long value = optionalNumber(node, name);
        if (value == null) {
            throw new IllegalArgumentException("Missing required field: " + name);
        }
        return value;
    }

    /**
     * Token details are a JSON object of token counters. Mirrors the TypeScript
     * {@code TokenDetails = Record<string, json>}.
     */
    public record TokenDetails(ObjectNode value) {
        public TokenDetails {
            Objects.requireNonNull(value, "value");
            value = value.deepCopy();
        }

        @Override public ObjectNode value() { return value.deepCopy(); }
    }

    /**
     * Per-request usage. Mirrors the TypeScript {@code RequestUsageData} schema.
     */
    public record RequestUsageData(long inputTokens, long outputTokens, Long totalTokens,
                                   JsonNode inputTokensDetails, JsonNode outputTokensDetails, String endpoint) {
        public RequestUsageData {
            if (inputTokens < 0 || outputTokens < 0 || totalTokens != null && totalTokens < 0) {
                throw new IllegalArgumentException("Negative usage");
            }
            inputTokensDetails = TypesJson.copy(inputTokensDetails);
            outputTokensDetails = TypesJson.copy(outputTokensDetails);
        }

        public RequestUsageData(long inputTokens, long outputTokens, String endpoint) {
            this(inputTokens, outputTokens, Math.addExact(inputTokens, outputTokens), null, null, endpoint);
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("inputTokens", inputTokens);
            node.put("outputTokens", outputTokens);
            node.put("totalTokens", totalTokens == null ? inputTokens + outputTokens : totalTokens);
            TypesJson.putNode(node, "inputTokensDetails", inputTokensDetails);
            TypesJson.putNode(node, "outputTokensDetails", outputTokensDetails);
            TypesJson.putText(node, "endpoint", endpoint);
            return node;
        }

        public static RequestUsageData fromJson(JsonNode node) {
            long input = UsageData.requiredNumber(node, "inputTokens");
            long output = UsageData.requiredNumber(node, "outputTokens");
            Long total = UsageData.optionalNumber(node, "totalTokens");
            return new RequestUsageData(input, output, total,
                    TypesJson.optNode(node, "inputTokensDetails"),
                    TypesJson.optNode(node, "outputTokensDetails"),
                    TypesJson.optText(node, "endpoint"));
        }
    }
}
