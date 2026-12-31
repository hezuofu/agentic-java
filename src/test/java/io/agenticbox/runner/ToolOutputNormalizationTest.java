package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import org.junit.jupiter.api.Test;

/** Mirrors {@code projectStructuredToolOutput} / {@code normalizeStructuredToolOutput}. */
class ToolOutputNormalizationTest {

    private static JsonNode parse(String text) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(text);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void textAndImageOutputsProjectToProtocolItems() {
        var text = ToolOutputNormalization.project(parse("{\"type\":\"text\",\"text\":\"hi\"}"), null);
        assertEquals("input_text", text.item().get("type").asText());
        assertEquals("hi", text.item().get("text").asText());
        assertFalse(text.hasUnrepresentedFields());

        var image = ToolOutputNormalization.project(
            parse("{\"type\":\"image\",\"image\":{\"data\":\"QUJD\",\"mediaType\":\"image/png\"}}"),
            null);
        assertEquals("input_image", image.item().get("type").asText());
        assertEquals("data:image/png;base64,QUJD", image.item().get("image").asText());
        assertFalse(image.hasUnrepresentedFields());
    }

    @Test
    void fileReferencesCarryDataUrlsAndFilenames() {
        var file = ToolOutputNormalization.project(parse(
            "{\"type\":\"file\",\"file\":{\"data\":\"QUJD\",\"mediaType\":\"text/plain\","
                + "\"filename\":\"a.txt\"}}"), null);
        assertEquals("input_file", file.item().get("type").asText());
        assertEquals("data:text/plain;base64,QUJD", file.item().get("file").asText());
        assertEquals("a.txt", file.item().get("filename").asText());

        var legacy = ToolOutputNormalization.project(parse(
            "{\"type\":\"file\",\"fileData\":\"QUJD\",\"mediaType\":\"text/plain\","
                + "\"filename\":\"b.txt\"}"), null);
        assertEquals("data:text/plain;base64,QUJD", legacy.item().get("file").asText());
    }

    @Test
    void unknownShapesAndDroppedFieldsAreVisible() {
        assertNull(ToolOutputNormalization.project(parse("{\"type\":\"video\"}"), null));
        assertNull(ToolOutputNormalization.project(parse("\"plain\""), null));

        var withExtra = ToolOutputNormalization.project(
            parse("{\"type\":\"text\",\"text\":\"hi\",\"extra\":1}"), null);
        assertTrue(withExtra.hasUnrepresentedFields(), "a dropped source field must be reported");

        var withFileUrl = ToolOutputNormalization.project(
            parse("{\"type\":\"file\",\"file\":{\"url\":\"https://x/y\",\"filename\":\"y\"}}"), null);
        assertFalse(withFileUrl.hasUnrepresentedFields());
        assertEquals("https://x/y", withFileUrl.item().get("file").get("url").asText());
    }
}
