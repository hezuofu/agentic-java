package io.agenticbox.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import io.agenticbox.error.UserError;
import java.util.List;

/**
 * Settings to use when calling an LLM.
 *
 * <p>Mirrors the TypeScript {@code ModelSettings}. Optional scalar fields use boxed types so
 * {@code null} means "not provided" (no primitive-ambiguity). Booleans that carry documented
 * defaults ({@code parallelToolCalls}, {@code store}, {@code preserveRawUsage}) are resolved in
 * {@link #builder()} / {@link #defaults()}.
 *
 * <p>JSON-backed fields are stored defensively (deep-copied) and returned as copies. The static
 * {@link #merge(ModelSettings, ModelSettings)} deep-merges {@code reasoning}, {@code text},
 * {@code promptCacheOptions} and {@code providerData} object maps and nests the retry backoff
 * merge, following the TypeScript {@code mergeModelSettings}.
 */
public final class ModelSettings {

    /** Upper bound for {@code timeoutMs}, matching the TypeScript SDK. */
    public static final int MAX_MODEL_TIMEOUT_MS = Integer.MAX_VALUE;

    private final Long timeoutMs;
    private final Double temperature;
    private final Double topP;
    private final Double frequencyPenalty;
    private final Double presencePenalty;
    private final String toolChoice;
    private final Boolean parallelToolCalls;
    private final String truncation;
    private final Integer maxTokens;
    private final Boolean store;
    private final String promptCacheRetention;
    private final JsonNode promptCacheOptions;
    private final JsonNode contextManagement;
    private final JsonNode reasoning;
    private final JsonNode text;
    private final JsonNode providerData;
    private final ModelRetrySettings retry;
    private final Boolean preserveRawUsage;

    /**
     * Builds settings from an untyped map, the shape memory config accepts for
     * {@code phaseOneModelSettings}/{@code phaseTwoModelSettings}.
     *
     * <p>Unknown keys are ignored, matching how the reference treats extra {@code ModelSettings}
     * fields it does not read; recognised values are coerced from numbers, booleans, strings and
     * nested maps.</p>
     */
    public static ModelSettings fromMap(Map<String, Object> values) {
        if (values == null || values.isEmpty()) {
            return defaults();
        }
        Builder builder = builder();
        builder.timeoutMs(longValue(values.get("timeoutMs")));
        builder.temperature(doubleValue(values.get("temperature")));
        builder.topP(doubleValue(values.get("topP")));
        builder.frequencyPenalty(doubleValue(values.get("frequencyPenalty")));
        builder.presencePenalty(doubleValue(values.get("presencePenalty")));
        builder.toolChoice(stringValue(values.get("toolChoice")));
        builder.parallelToolCalls(booleanValue(values.get("parallelToolCalls")));
        builder.truncation(stringValue(values.get("truncation")));
        builder.maxTokens(intValue(values.get("maxTokens")));
        builder.store(booleanValue(values.get("store")));
        builder.promptCacheRetention(stringValue(values.get("promptCacheRetention")));
        builder.promptCacheOptions(jsonValue(values.get("promptCacheOptions")));
        builder.contextManagement(jsonValue(values.get("contextManagement")));
        builder.reasoning(jsonValue(values.get("reasoning")));
        builder.text(jsonValue(values.get("text")));
        builder.providerData(jsonValue(values.get("providerData")));
        builder.preserveRawUsage(booleanValue(values.get("preserveRawUsage")));
        return builder.build();
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private static Long longValue(Object value) {
        return value instanceof Number number ? number.longValue() : null;
    }

    private static Integer intValue(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static Double doubleValue(Object value) {
        return value instanceof Number number ? number.doubleValue() : null;
    }

    private static Boolean booleanValue(Object value) {
        return value instanceof Boolean flag ? flag : null;
    }

    private static String stringValue(Object value) {
        return value instanceof String text && !text.isEmpty() ? text : null;
    }

    private static JsonNode jsonValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof JsonNode node) {
            return node;
        }
        return MAPPER.valueToTree(value);
    }

    private ModelSettings(Builder b) {
        this.timeoutMs = b.timeoutMs;
        this.temperature = b.temperature;
        this.topP = b.topP;
        this.frequencyPenalty = b.frequencyPenalty;
        this.presencePenalty = b.presencePenalty;
        this.toolChoice = b.toolChoice;
        this.parallelToolCalls = b.parallelToolCalls;
        this.truncation = b.truncation;
        this.maxTokens = b.maxTokens;
        this.store = b.store;
        this.promptCacheRetention = b.promptCacheRetention;
        this.promptCacheOptions = copy(b.promptCacheOptions);
        this.contextManagement = copy(b.contextManagement);
        this.reasoning = copy(b.reasoning);
        this.text = copy(b.text);
        this.providerData = copy(b.providerData);
        this.retry = b.retry;
        this.preserveRawUsage = b.preserveRawUsage;
        validateTimeoutMs(timeoutMs);
    }

    /**
     * Validates {@code timeoutMs}. Must be greater than 0 and less than or equal to
     * {@link #MAX_MODEL_TIMEOUT_MS} when provided; otherwise throws {@link UserError}.
     */
    public static void validateTimeoutMs(Long timeoutMs) {
        if (timeoutMs == null) {
            return;
        }
        if (timeoutMs <= 0 || timeoutMs > MAX_MODEL_TIMEOUT_MS) {
            throw new UserError("modelSettings.timeoutMs must be a positive finite number less than or equal to "
                    + MAX_MODEL_TIMEOUT_MS + " when provided.");
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static ModelSettings defaults() {
        return builder().build();
    }

    // ---------------------------------------------------------------------
    // Accessors
    // ---------------------------------------------------------------------

    public Long timeoutMs() {
        return timeoutMs;
    }

    public Double temperature() {
        return temperature;
    }

    public Double topP() {
        return topP;
    }

    public Double frequencyPenalty() {
        return frequencyPenalty;
    }

    public Double presencePenalty() {
        return presencePenalty;
    }

    public String toolChoice() {
        return toolChoice;
    }

    public Boolean parallelToolCalls() {
        return parallelToolCalls != null ? parallelToolCalls : false;
    }

    public String truncation() {
        return truncation;
    }

    public Integer maxTokens() {
        return maxTokens;
    }

    public Boolean store() {
        return store != null ? store : true;
    }

    /** The configured value, or {@code null} when the provider default applies. */
    public Boolean storeOrNull() {
        return store;
    }

    public String promptCacheRetention() {
        return promptCacheRetention;
    }

    public JsonNode promptCacheOptions() {
        return copy(promptCacheOptions);
    }

    public JsonNode contextManagement() {
        return copy(contextManagement);
    }

    public JsonNode reasoning() {
        return copy(reasoning);
    }

    public JsonNode text() {
        return copy(text);
    }

    public JsonNode providerData() {
        return copy(providerData);
    }

    public ModelRetrySettings retry() {
        return retry;
    }

    public Boolean preserveRawUsage() {
        return preserveRawUsage != null ? preserveRawUsage : false;
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    /** JSON-compatible settings; the runtime retry policy is intentionally omitted. */
    public ObjectNode toJson() {
        ObjectNode result = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        if (timeoutMs != null) result.put("timeoutMs", timeoutMs);
        if (temperature != null) result.put("temperature", temperature);
        if (topP != null) result.put("topP", topP);
        if (frequencyPenalty != null) result.put("frequencyPenalty", frequencyPenalty);
        if (presencePenalty != null) result.put("presencePenalty", presencePenalty);
        if (toolChoice != null) result.put("toolChoice", toolChoice);
        if (parallelToolCalls != null) result.put("parallelToolCalls", parallelToolCalls);
        if (truncation != null) result.put("truncation", truncation);
        if (maxTokens != null) result.put("maxTokens", maxTokens);
        if (store != null) result.put("store", store);
        if (promptCacheRetention != null) result.put("promptCacheRetention", promptCacheRetention);
        if (promptCacheOptions != null) result.set("promptCacheOptions", promptCacheOptions.deepCopy());
        if (contextManagement != null) result.set("contextManagement", contextManagement.deepCopy());
        if (reasoning != null) result.set("reasoning", reasoning.deepCopy());
        if (text != null) result.set("text", text.deepCopy());
        if (providerData != null) result.set("providerData", providerData.deepCopy());
        if (retry != null) {
            ObjectNode retryJson = result.putObject("retry");
            if (retry.maxRetries() != null) retryJson.put("maxRetries", retry.maxRetries());
            var backoff = retry.backoff();
            if (backoff != null) {
                retryJson.putObject("backoff")
                        .put("initialDelayMs", backoff.initialDelayMs())
                        .put("maxDelayMs", backoff.maxDelayMs())
                        .put("multiplier", backoff.multiplier())
                        .put("jitter", backoff.jitter());
            }
        }
        if (preserveRawUsage != null) result.put("preserveRawUsage", preserveRawUsage);
        return result;
    }

    // ---------------------------------------------------------------------
    // Merge
    // ---------------------------------------------------------------------

    /**
     * Merges {@code inherited} and {@code override}. Scalar fields are overridden when the
     * override is non-null; {@code reasoning}, {@code text}, {@code promptCacheOptions} and
     * {@code providerData} are deep-merged when both sides are plain JSON objects; retry settings
     * (including backoff) are merged field-wise.
     */
    public static ModelSettings merge(ModelSettings inherited, ModelSettings override) {
        if (inherited == null) {
            return override;
        }
        if (override == null) {
            return inherited;
        }
        return builder()
                .timeoutMs(override.timeoutMs != null ? override.timeoutMs : inherited.timeoutMs)
                .temperature(override.temperature != null ? override.temperature : inherited.temperature)
                .topP(override.topP != null ? override.topP : inherited.topP)
                .frequencyPenalty(override.frequencyPenalty != null ? override.frequencyPenalty : inherited.frequencyPenalty)
                .presencePenalty(override.presencePenalty != null ? override.presencePenalty : inherited.presencePenalty)
                .toolChoice(override.toolChoice != null ? override.toolChoice : inherited.toolChoice)
                .parallelToolCalls(override.parallelToolCalls != null ? override.parallelToolCalls : inherited.parallelToolCalls)
                .truncation(override.truncation != null ? override.truncation : inherited.truncation)
                .maxTokens(override.maxTokens != null ? override.maxTokens : inherited.maxTokens)
                .store(override.store != null ? override.store : inherited.store)
                .promptCacheRetention(override.promptCacheRetention != null ? override.promptCacheRetention : inherited.promptCacheRetention)
                .promptCacheOptions(deepMergeObjects(inherited.promptCacheOptions, override.promptCacheOptions))
                .contextManagement(override.contextManagement != null ? override.contextManagement : inherited.contextManagement)
                .reasoning(deepMergeObjects(inherited.reasoning, override.reasoning))
                .text(deepMergeObjects(inherited.text, override.text))
                .providerData(deepMergeObjects(inherited.providerData, override.providerData))
                .retry(ModelRetrySettings.merge(inherited.retry, override.retry))
                .preserveRawUsage(override.preserveRawUsage != null ? override.preserveRawUsage : inherited.preserveRawUsage)
                .build();
    }

    private static JsonNode deepMergeObjects(JsonNode inherited, JsonNode override) {
        if (inherited == null || !inherited.isObject()) {
            return copy(override);
        }
        if (override == null || !override.isObject()) {
            return copy(inherited);
        }
        ObjectNode result = (ObjectNode) inherited.deepCopy();
        override.fields().forEachRemaining(entry -> {
            String key = entry.getKey();
            JsonNode value = entry.getValue();
            JsonNode existing = result.get(key);
            if (existing != null && existing.isObject() && value.isObject()) {
                result.set(key, deepMergeObjects(existing, value));
            } else {
                result.set(key, value.deepCopy());
            }
        });
        return result;
    }

    static JsonNode copy(JsonNode value) {
        return value == null ? null : value.deepCopy();
    }

    // ---------------------------------------------------------------------
    // Builder
    // ---------------------------------------------------------------------

    public static final class Builder {
        private Long timeoutMs;
        private Double temperature;
        private Double topP;
        private Double frequencyPenalty;
        private Double presencePenalty;
        private String toolChoice;
        private Boolean parallelToolCalls;
        private String truncation;
        private Integer maxTokens;
        private Boolean store;
        private String promptCacheRetention;
        private JsonNode promptCacheOptions;
        private JsonNode contextManagement;
        private JsonNode reasoning;
        private JsonNode text;
        private JsonNode providerData;
        private ModelRetrySettings retry;
        private Boolean preserveRawUsage;

        public Builder() {
        }

        private Builder(ModelSettings existing) {
            this.timeoutMs = existing.timeoutMs;
            this.temperature = existing.temperature;
            this.topP = existing.topP;
            this.frequencyPenalty = existing.frequencyPenalty;
            this.presencePenalty = existing.presencePenalty;
            this.toolChoice = existing.toolChoice;
            this.parallelToolCalls = existing.parallelToolCalls;
            this.truncation = existing.truncation;
            this.maxTokens = existing.maxTokens;
            this.store = existing.store;
            this.promptCacheRetention = existing.promptCacheRetention;
            this.promptCacheOptions = copy(existing.promptCacheOptions);
            this.contextManagement = copy(existing.contextManagement);
            this.reasoning = copy(existing.reasoning);
            this.text = copy(existing.text);
            this.providerData = copy(existing.providerData);
            this.retry = existing.retry;
            this.preserveRawUsage = existing.preserveRawUsage;
        }

        public Builder timeoutMs(Long timeoutMs) {
            this.timeoutMs = timeoutMs;
            return this;
        }

        public Builder temperature(Double temperature) {
            this.temperature = temperature;
            return this;
        }

        public Builder topP(Double topP) {
            this.topP = topP;
            return this;
        }

        public Builder frequencyPenalty(Double frequencyPenalty) {
            this.frequencyPenalty = frequencyPenalty;
            return this;
        }

        public Builder presencePenalty(Double presencePenalty) {
            this.presencePenalty = presencePenalty;
            return this;
        }

        public Builder toolChoice(String toolChoice) {
            this.toolChoice = toolChoice;
            return this;
        }

        public Builder parallelToolCalls(Boolean parallelToolCalls) {
            this.parallelToolCalls = parallelToolCalls;
            return this;
        }

        public Builder truncation(String truncation) {
            this.truncation = truncation;
            return this;
        }

        public Builder maxTokens(Integer maxTokens) {
            this.maxTokens = maxTokens;
            return this;
        }

        public Builder store(Boolean store) {
            this.store = store;
            return this;
        }

        public Builder promptCacheRetention(String promptCacheRetention) {
            this.promptCacheRetention = promptCacheRetention;
            return this;
        }

        public Builder promptCacheOptions(JsonNode promptCacheOptions) {
            this.promptCacheOptions = promptCacheOptions;
            return this;
        }

        public Builder contextManagement(JsonNode contextManagement) {
            this.contextManagement = contextManagement;
            return this;
        }

        public Builder contextManagement(List<JsonNode> contextManagement) {
            this.contextManagement = array(contextManagement);
            return this;
        }

        public Builder reasoning(JsonNode reasoning) {
            this.reasoning = reasoning;
            return this;
        }

        public Builder text(JsonNode text) {
            this.text = text;
            return this;
        }

        public Builder providerData(JsonNode providerData) {
            this.providerData = providerData;
            return this;
        }

        public Builder providerData(ObjectNode providerData) {
            this.providerData = providerData;
            return this;
        }

        public Builder retry(ModelRetrySettings retry) {
            this.retry = retry;
            return this;
        }

        public Builder preserveRawUsage(Boolean preserveRawUsage) {
            this.preserveRawUsage = preserveRawUsage;
            return this;
        }

        public ModelSettings build() {
            return new ModelSettings(this);
        }

        private static JsonNode array(List<JsonNode> items) {
            if (items == null) {
                return null;
            }
            ArrayNode arrayNode = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            for (JsonNode item : items) {
                arrayNode.add(item == null ? null : item.deepCopy());
            }
            return arrayNode;
        }
    }
}
