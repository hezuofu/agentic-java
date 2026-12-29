package io.agenticbox;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record RequestUsage(long inputTokens, long outputTokens, long totalTokens,
                           Map<String, Long> inputTokensDetails, Map<String, Long> outputTokensDetails,
                           String endpoint) {
    public RequestUsage {
        if (inputTokens < 0 || outputTokens < 0 || totalTokens < 0) throw new IllegalArgumentException("Negative usage");
        inputTokensDetails = copyDetails(inputTokensDetails);
        outputTokensDetails = copyDetails(outputTokensDetails);
    }

    public RequestUsage(long inputTokens, long outputTokens, String endpoint) {
        this(inputTokens, outputTokens, Math.addExact(inputTokens, outputTokens), Map.of(), Map.of(), endpoint);
    }

    /**
     * Reconstructs a {@code RequestUsage} from a JSON-compatible wire value, mirroring the TypeScript
     * {@code RequestUsage.fromJSON}. Accepts camelCase ({@code inputTokens}) and snake_case
     * ({@code input_tokens}) keys for the token counters and detail maps; {@code totalTokens} defaults
     * to {@code inputTokens + outputTokens}; details default to empty maps; {@code endpoint} is optional.
     * Missing or JSON-null token fields are treated as zero. Negative counts and malformed non-numeric
     * values raise {@link IllegalArgumentException}.
     */
    public static RequestUsage fromJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return new RequestUsage(0, 0, (String) null);
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException("RequestUsage must be a JSON object");
        }
        long input = longField(node, 0, "inputTokens", "input_tokens");
        long output = longField(node, 0, "outputTokens", "output_tokens");
        Long total = optionalLongField(node, "totalTokens", "total_tokens");
        Map<String, Long> inputDetails = detailMap(field(node, "inputTokensDetails", "input_tokens_details"));
        Map<String, Long> outputDetails = detailMap(field(node, "outputTokensDetails", "output_tokens_details"));
        String endpoint = stringField(node, "endpoint");
        return new RequestUsage(input, output, total != null ? total : Math.addExact(input, output),
                inputDetails, outputDetails, endpoint);
    }

    /** TypeScript-compatible alias for {@link #fromJson(JsonNode)}. */
    public static RequestUsage fromJSON(JsonNode node) {
        return fromJson(node);
    }

    // ----- package-private helpers shared with Model.Usage -----

    /** First present, non-null field among {@code names}; returns {@code null} when all are absent/null. */
    static JsonNode field(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.get(name);
            if (value != null && !value.isNull()) return value;
        }
        return null;
    }

    /** Numeric field with a default; missing/JSON-null yields {@code dflt}. */
    static long longField(JsonNode node, long dflt, String... names) {
        JsonNode value = field(node, names);
        return value == null ? dflt : numberValue(value, names[0]);
    }

    /** Numeric field that may be absent; missing/JSON-null yields {@code null}. */
    static Long optionalLongField(JsonNode node, String... names) {
        JsonNode value = field(node, names);
        return value == null ? null : numberValue(value, names[0]);
    }

    /** String field; missing/JSON-null yields {@code null}, non-string values raise. */
    static String stringField(JsonNode node, String name) {
        JsonNode value = field(node, name);
        if (value == null) return null;
        if (!value.isTextual()) throw new IllegalArgumentException("Usage field must be a string: " + name);
        return value.textValue();
    }

    /** Coerces a JSON number to {@code long}, rejecting non-numeric leaves. */
    static long numberValue(JsonNode value, String name) {
        if (!value.isNumber()) throw new IllegalArgumentException("Usage field must be numeric: " + name);
        return value.longValue();
    }

    /** Single detail object (RequestUsage). Missing or JSON-null becomes an empty map. */
    static Map<String, Long> detailMap(JsonNode value) {
        if (value == null || value.isNull()) return Map.of();
        if (!value.isObject()) throw new IllegalArgumentException("Token details must be an object");
        return parseDetailObject(value);
    }

    /** Detail object or array (Usage); each object yields one map, missing becomes an empty list. */
    static List<Map<String, Long>> detailList(JsonNode value) {
        if (value == null || value.isNull()) return List.of();
        if (value.isArray()) {
            List<Map<String, Long>> list = new ArrayList<>();
            for (JsonNode item : value) {
                if (!item.isObject()) throw new IllegalArgumentException("Token details array items must be objects");
                list.add(parseDetailObject(item));
            }
            return list;
        }
        if (!value.isObject()) throw new IllegalArgumentException("Token details must be an object or array");
        return List.of(parseDetailObject(value));
    }

    /** Per-request entries from {@code requestUsageEntries}/{@code request_usage_entries}. */
    static List<RequestUsage> requestEntries(JsonNode node) {
        JsonNode value = field(node, "requestUsageEntries", "request_usage_entries");
        if (value == null || !value.isArray()) return List.of();
        List<RequestUsage> list = new ArrayList<>();
        for (JsonNode item : value) {
            list.add(fromJson(item));
        }
        return list;
    }

    private static Map<String, Long> parseDetailObject(JsonNode object) {
        Map<String, Long> map = new LinkedHashMap<>();
        var it = object.fields();
        while (it.hasNext()) {
            var e = it.next();
            JsonNode value = e.getValue();
            if (!value.isNumber()) throw new IllegalArgumentException("Token detail values must be numeric: " + e.getKey());
            map.put(e.getKey(), value.longValue());
        }
        return map;
    }

    static Map<String, Long> copyDetails(Map<String, Long> details) {
        if (details == null) return Map.of();
        var copied = Map.copyOf(details);
        if (copied.values().stream().anyMatch(n -> n < 0)) throw new IllegalArgumentException("Negative token count");
        return copied;
    }
}
