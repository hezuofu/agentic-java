package io.agenticbox.memory;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Model;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CompactionKeysTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test void canonicalKeyIgnoresObjectKeyOrder() {
        String left = CompactionKeys.canonicalKey(mapper.valueToTree(Map.of("b", 1, "a", 2, "nested", Map.of("y", 1, "x", 2))));
        String right = CompactionKeys.canonicalKey(mapper.valueToTree(Map.of("nested", Map.of("x", 2, "y", 1), "a", 2, "b", 1)));
        assertEquals(left, right);
    }

    @Test void canonicalKeyPreservesArrayOrder() {
        String left = CompactionKeys.canonicalKey(mapper.valueToTree(List.of(1, 2, Map.of("b", 1, "a", 2))));
        String right = CompactionKeys.canonicalKey(mapper.valueToTree(List.of(1, 2, Map.of("a", 2, "b", 1))));
        assertEquals(left, right);
        assertNotEquals(left, CompactionKeys.canonicalKey(mapper.valueToTree(List.of(2, 1, Map.of("a", 2, "b", 1)))));
    }

    @Test void itemKeyIsStableAcrossEquivalentItems() {
        Model.Item item1 = new Model.Item(Model.Kind.TOOL_CALL, "c", "tool",
                mapper.valueToTree(Map.of("b", 1, "a", 2)));
        Model.Item item2 = new Model.Item(Model.Kind.TOOL_CALL, "c", "tool",
                mapper.valueToTree(Map.of("a", 2, "b", 1)));
        assertEquals(CompactionKeys.canonicalKey(item1), CompactionKeys.canonicalKey(item2));
    }
}
