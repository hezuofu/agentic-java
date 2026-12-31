package io.agenticbox.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelSettingsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode obj(Object... kv) {
        ObjectNode node = MAPPER.createObjectNode();
        for (int i = 0; i < kv.length; i += 2) {
            String key = (String) kv[i];
            Object value = kv[i + 1];
            if (value instanceof Number n) {
                node.put(key, n.doubleValue());
            } else if (value instanceof Boolean b) {
                node.put(key, b);
            } else if (value instanceof String s) {
                node.put(key, s);
            } else if (value instanceof ObjectNode o) {
                node.set(key, o);
            } else {
                throw new IllegalArgumentException("unsupported test value " + value);
            }
        }
        return node;
    }

    @Test
    void timeoutValidationRejectsNonPositiveAndTooLarge() {
        assertThrows(UserError.class, () -> ModelSettings.builder().timeoutMs(0L).build());
        assertThrows(UserError.class, () -> ModelSettings.builder().timeoutMs(-1L).build());
        assertThrows(UserError.class, () -> ModelSettings.builder().timeoutMs((long) Integer.MAX_VALUE + 1L).build());
        assertThrows(UserError.class, () -> ModelSettings.validateTimeoutMs(-5L));
        ModelSettings settings = ModelSettings.builder().timeoutMs(5_000L).build();
        assertEquals(5_000L, settings.timeoutMs());
    }

    @Test
    void defaultsApplyDocumentedBooleanDefaults() {
        ModelSettings settings = ModelSettings.defaults();
        assertFalse(settings.parallelToolCalls());
        assertTrue(settings.store());
        assertFalse(settings.preserveRawUsage());
        assertNull(settings.timeoutMs());
        assertNull(settings.temperature());
        assertNull(settings.maxTokens());
        assertNull(settings.toolChoice());
    }

    @Test
    void builderResolvesDefaultsWhenUnset() {
        ModelSettings settings = ModelSettings.builder().temperature(0.7).build();
        assertEquals(0.7, settings.temperature());
        assertFalse(settings.parallelToolCalls());
        assertTrue(settings.store());
    }

    @Test
    void scalarOverrideWinsInMerge() {
        ModelSettings inherited = ModelSettings.builder().temperature(0.5).maxTokens(100).store(false).build();
        ModelSettings override = ModelSettings.builder().temperature(0.9).build();
        ModelSettings merged = ModelSettings.merge(inherited, override);
        assertEquals(0.9, merged.temperature());
        assertEquals(100, merged.maxTokens());
        assertFalse(merged.store());
        assertNull(merged.timeoutMs());
    }

    @Test
    void reasoningAndTextAndPromptCacheOptionsDeepMerge() {
        ModelSettings inherited = ModelSettings.builder()
                .reasoning(obj("effort", "low"))
                .text(obj("verbosity", "low"))
                .promptCacheOptions(obj("mode", "implicit"))
                .build();
        ModelSettings override = ModelSettings.builder()
                .reasoning(obj("summary", "concise"))
                .text(obj("verbosity", "high"))
                .promptCacheOptions(obj("ttl", "30m"))
                .build();
        ModelSettings merged = ModelSettings.merge(inherited, override);
        assertEquals("low", merged.reasoning().get("effort").asText());
        assertEquals("concise", merged.reasoning().get("summary").asText());
        assertEquals("high", merged.text().get("verbosity").asText());
        assertEquals("implicit", merged.promptCacheOptions().get("mode").asText());
        assertEquals("30m", merged.promptCacheOptions().get("ttl").asText());
    }

    @Test
    void providerDataDeepMergesNestedObjects() {
        ObjectNode inheritedPd = obj("nested", obj("a", 1.0)).deepCopy();
        ObjectNode overridePd = obj("nested", obj("b", 2.0)).deepCopy();
        ModelSettings inherited = ModelSettings.builder().providerData(inheritedPd).build();
        ModelSettings override = ModelSettings.builder().providerData(overridePd).build();
        ModelSettings merged = ModelSettings.merge(inherited, override);
        assertEquals(1.0, merged.providerData().get("nested").get("a").asDouble());
        assertEquals(2.0, merged.providerData().get("nested").get("b").asDouble());
    }

    @Test
    void retrySettingsMergeNestedBackoff() {
        ModelRetrySettings inherited = ModelRetrySettings.builder()
                .maxRetries(1)
                .backoff(ModelRetryBackoffSettings.builder().initialDelayMs(500).jitter(false).build())
                .build();
        ModelRetrySettings override = ModelRetrySettings.builder()
                .maxRetries(3)
                .backoff(ModelRetryBackoffSettings.builder().multiplier(3).build())
                .build();
        ModelRetrySettings merged = ModelRetrySettings.merge(inherited, override);
        assertEquals(3, merged.maxRetries());
        assertEquals(500, merged.backoff().initialDelayMs());
        assertEquals(3, merged.backoff().multiplier());
        assertFalse(merged.backoff().jitter());
    }

    @Test
    void jsonFieldsAreDefensivelyCopied() {
        ObjectNode reasoning = obj("effort", "low");
        ModelSettings settings = ModelSettings.builder().reasoning(reasoning).build();
        reasoning.put("effort", "high");
        assertEquals("low", settings.reasoning().get("effort").asText());
        ((ObjectNode) settings.reasoning()).put("effort", "x");
        assertEquals("low", settings.reasoning().get("effort").asText());
    }

    @Test
    void contextManagementAcceptsListOfJsonNodes() {
        ModelSettings settings = ModelSettings.builder()
                .contextManagement(java.util.List.of(obj("type", "compaction"), obj("type", "server_side")))
                .build();
        assertTrue(settings.contextManagement().isArray());
        assertEquals(2, settings.contextManagement().size());
        assertEquals("compaction", settings.contextManagement().get(0).get("type").asText());
    }

    @Test
    void toBuilderRoundTripsAllScalars() {
        ModelSettings original = ModelSettings.builder()
                .timeoutMs(1000L).temperature(0.3).topP(0.9).frequencyPenalty(0.5).presencePenalty(0.2)
                .toolChoice("required").parallelToolCalls(true).truncation("auto").maxTokens(2048)
                .store(false).promptCacheRetention("24h").preserveRawUsage(true).build();
        ModelSettings roundTripped = original.toBuilder().build();
        assertEquals(original.timeoutMs(), roundTripped.timeoutMs());
        assertEquals(original.temperature(), roundTripped.temperature());
        assertEquals(original.topP(), roundTripped.topP());
        assertEquals(original.frequencyPenalty(), roundTripped.frequencyPenalty());
        assertEquals(original.presencePenalty(), roundTripped.presencePenalty());
        assertEquals(original.toolChoice(), roundTripped.toolChoice());
        assertTrue(roundTripped.parallelToolCalls());
        assertEquals(original.truncation(), roundTripped.truncation());
        assertEquals(original.maxTokens(), roundTripped.maxTokens());
        assertFalse(roundTripped.store());
        assertEquals(original.promptCacheRetention(), roundTripped.promptCacheRetention());
        assertTrue(roundTripped.preserveRawUsage());
    }

    @Test
    void toJsonEmitsEveryReferenceKeyAndFromMapRoundTrips() {
        ModelSettings settings = ModelSettings.fromMap(Map.ofEntries(
            Map.entry("timeoutMs", 5_000),
            Map.entry("temperature", 0.3),
            Map.entry("topP", 0.9),
            Map.entry("frequencyPenalty", 0.1),
            Map.entry("presencePenalty", 0.2),
            Map.entry("toolChoice", "auto"),
            Map.entry("parallelToolCalls", true),
            Map.entry("truncation", "auto"),
            Map.entry("maxTokens", 512),
            Map.entry("store", false),
            Map.entry("promptCacheRetention", "24h"),
            Map.entry("promptCacheOptions", Map.of("mode", "explicit", "ttl", "30m")),
            Map.entry("contextManagement", List.of(Map.of("type", "compaction", "compactThreshold", 1000))),
            Map.entry("reasoning", Map.of("effort", "high", "context", "all_turns", "summary", "auto")),
            Map.entry("text", Map.of("verbosity", "low")),
            Map.entry("providerData", Map.of("vendor", "x")),
            Map.entry("preserveRawUsage", true)));

        ObjectNode json = settings.toJson();
        for (String key : List.of("timeoutMs", "temperature", "topP", "frequencyPenalty",
                "presencePenalty", "toolChoice", "parallelToolCalls", "truncation", "maxTokens",
                "store", "promptCacheRetention", "promptCacheOptions", "contextManagement",
                "reasoning", "text", "providerData", "preserveRawUsage")) {
            assertTrue(json.has(key), "missing " + key);
        }
        assertEquals("high", json.get("reasoning").get("effort").asText());
        assertEquals("compaction", json.get("contextManagement").get(0).get("type").asText());
        assertEquals(5_000L, json.get("timeoutMs").asLong());
        assertFalse(json.get("store").asBoolean());
    }

    @Test
    void fromMapIgnoresUnknownKeysAndCoercesNumbers() {
        ModelSettings settings = ModelSettings.fromMap(Map.of(
            "temperature", 1,
            "maxTokens", 42.0,
            "unknownKey", "ignored"));

        assertEquals(1.0, settings.temperature());
        assertEquals(42, settings.maxTokens());
        assertNull(settings.toolChoice());
    }
}
