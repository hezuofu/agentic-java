package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** Mirrors {@code storedToolOutputMatches} in runner/sessionItems.ts. */
class StoredToolOutputMatchesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode parse(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void plainTextOutputsCompareAsText() {
        JsonNode stored = parse("\"hello\"");
        assertTrue(SessionItems.storedToolOutputMatches(parse("\"hello\""), stored, "hello", false, false));
        assertFalse(SessionItems.storedToolOutputMatches(parse("\"other\""), stored, "hello", false, false));
        assertFalse(SessionItems.storedToolOutputMatches(parse("\"hello\""), stored, "other", false, false));
    }

    @Test
    void outputSchemaTextFallsBackToTheLiteralWhenRerenderedJsonDiffers() {
        JsonNode stored = parse("\"{\\\"a\\\": 1}\"");
        // Same text round-trips through the schema check because the rerender is byte-identical.
        assertTrue(SessionItems.storedToolOutputMatches(stored, stored, "{\"a\": 1}", false, true));
        // Non-canonical spacing means the rerender differs, so the literal comparison decides.
        JsonNode loose = parse("\"{\\\"a\\\":  1}\"");
        assertFalse(SessionItems.storedToolOutputMatches(loose, loose, "{\"a\": 1}", false, true));
        assertTrue(SessionItems.storedToolOutputMatches(loose, loose, "{\"a\":  1}", false, true));
    }

    @Test
    void structuredBlocksMustMatchTheProjectedFinalOutput() {
        JsonNode stored = parse("[{\"type\":\"input_text\",\"text\":\"hi\"}]");
        String finalOutput = "{\"type\":\"text\",\"text\":\"hi\"}";
        assertTrue(SessionItems.storedToolOutputMatches(stored, stored, finalOutput, false, false));
        assertFalse(SessionItems.storedToolOutputMatches(stored, stored,
            "{\"type\":\"text\",\"text\":\"bye\"}", false, false));
        assertFalse(SessionItems.storedToolOutputMatches(stored, stored, "not json", false, false));
    }

    @Test
    void unrepresentedProjectionFieldsAndMcpUnwrapAreRejected() {
        JsonNode stored = parse("[{\"type\":\"input_text\",\"text\":\"hi\"}]");
        assertFalse(SessionItems.storedToolOutputMatches(stored, stored,
            "{\"type\":\"text\",\"text\":\"hi\",\"extra\":1}", false, false),
            "a dropped source field must not reconcile");
        assertFalse(SessionItems.storedToolOutputMatches(stored, stored,
            "[{\"type\":\"text\",\"text\":\"hi\"}]", true, false),
            "the MCP adapter never keeps a single block for an array payload");
        assertTrue(SessionItems.storedToolOutputMatches(stored, stored,
            "[{\"type\":\"text\",\"text\":\"hi\"}]", false, false));
    }

    @Test
    void blockCountAndSelectionShapeMustAgree() {
        JsonNode stored = parse("[{\"type\":\"input_text\",\"text\":\"hi\"},"
            + "{\"type\":\"input_text\",\"text\":\"there\"}]");
        assertTrue(SessionItems.storedToolOutputMatches(stored, stored,
            "[{\"type\":\"text\",\"text\":\"hi\"},{\"type\":\"text\",\"text\":\"there\"}]", false, false));
        assertFalse(SessionItems.storedToolOutputMatches(stored, stored,
            "{\"type\":\"text\",\"text\":\"hi\"}", false, false),
            "one projected block cannot witness two stored blocks");
        assertFalse(SessionItems.storedToolOutputMatches(parse("\"hi\""), stored, "hi", false, false),
            "a non-array selection cannot witness structured blocks");
    }
}
