package io.agenticbox.json;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonPointersTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void resolvesEscapedLocalPointers() throws Exception {
        var root = json.readTree("{\"$defs\":{\"a/b\":{\"x~y\":{\"type\":\"string\"}}}}");
        var resolved = JsonPointers.resolve(root, "#/$defs/a~1b/x~0y");
        assertEquals("string", resolved.path("type").asText());
        assertEquals(root, JsonPointers.resolve(root, "#"));
        assertNull(JsonPointers.resolve(root, "#/$defs/missing"));
        assertNull(JsonPointers.resolve(root, "https://example.com/schema"));
        assertNull(JsonPointers.resolve(root, "#/$defs/%ZZ"));
        assertNull(JsonPointers.resolve(root, "#/$defs/~2"));
    }

    @Test
    void resolvesArrayIndexes() throws Exception {
        var root = json.readTree("{\"anyOf\":[{\"type\":\"string\"},{\"type\":\"null\"}]}");
        assertEquals("null", JsonPointers.resolve(root, "#/anyOf/1/type").asText());
        assertNull(JsonPointers.resolve(root, "#/anyOf/01"));
        assertNull(JsonPointers.resolve(root, "#/anyOf/9"));
    }

    @Test
    void rejectsExcessiveDepth() throws Exception {
        var root = json.readTree("{\"a\":{\"b\":{}}}");
        assertDoesNotThrow(() -> JsonPointers.assertPhysicalDepth(root, 3));
        assertThrows(JsonSchemaDepthException.class,
            () -> JsonPointers.assertPhysicalDepth(root, 2));
    }
}
