package io.agenticbox.tools.hosted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ApplyPatchOperationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void parsesEveryOperation() {
        assertEquals(new ApplyPatchOperation.CreateFile("a.txt", "+x\n"),
                ApplyPatchOperation.fromJson(json("{\"type\":\"create_file\",\"path\":\"a.txt\",\"diff\":\"+x\\n\"}")));
        assertEquals(new ApplyPatchOperation.UpdateFile("a.txt", "-x\n+y\n", null),
                ApplyPatchOperation.fromJson(json("{\"type\":\"update_file\",\"path\":\"a.txt\",\"diff\":\"-x\\n+y\\n\"}")));
        assertEquals(new ApplyPatchOperation.UpdateFile("a.txt", "-x\n+y\n", "b.txt"),
                ApplyPatchOperation.fromJson(json("{\"type\":\"update_file\",\"path\":\"a.txt\",\"diff\":\"-x\\n+y\\n\",\"moveTo\":\"b.txt\"}")));
        assertEquals(new ApplyPatchOperation.DeleteFile("a.txt"),
                ApplyPatchOperation.fromJson(json("{\"type\":\"delete_file\",\"path\":\"a.txt\"}")));
    }

    @Test
    void toJsonRoundTrips() {
        ApplyPatchOperation[] ops = {
                new ApplyPatchOperation.CreateFile("a.txt", "+x\n"),
                new ApplyPatchOperation.UpdateFile("a.txt", "-x\n+y\n"),
                new ApplyPatchOperation.UpdateFile("a.txt", "-x\n+y\n", "b.txt"),
                new ApplyPatchOperation.DeleteFile("a.txt"),
        };
        for (ApplyPatchOperation op : ops) {
            assertEquals(op, ApplyPatchOperation.fromJson(op.toJson()));
        }
    }

    @Test
    void unknownTypeThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> ApplyPatchOperation.fromJson(json("{\"type\":\"nope\"}")));
    }

    @Test
    void missingPathThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> ApplyPatchOperation.fromJson(json("{\"type\":\"delete_file\"}")));
    }
}
