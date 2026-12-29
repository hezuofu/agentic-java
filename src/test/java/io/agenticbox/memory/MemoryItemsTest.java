package io.agenticbox.memory;

import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.Model;
import java.util.List;
import org.junit.jupiter.api.Test;

class MemoryItemsTest {

    @Test void structuralEqualityIgnoresObjectKeyOrder() {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        Model.Item a = new Model.Item(Model.Kind.TOOL_CALL, "c", "tool",
                mapper.valueToTree(java.util.Map.of("b", 1, "a", 2)));
        Model.Item b = new Model.Item(Model.Kind.TOOL_CALL, "c", "tool",
                mapper.valueToTree(java.util.Map.of("a", 2, "b", 1)));
        assertTrue(MemoryItems.structurallyEqual(a, b));
    }

    @Test void structuralEqualityDetectsDifferences() {
        assertFalse(MemoryItems.structurallyEqual(Model.Item.user("a"), Model.Item.user("b")));
        assertFalse(MemoryItems.structurallyEqual(
                List.of(Model.Item.user("a")), List.of(Model.Item.user("a"), Model.Item.user("b"))));
        assertTrue(MemoryItems.structurallyEqual(List.of(), List.of()));
    }

    @Test void snapshotRejectsNullItems() {
        List<Model.Item> withNull = new java.util.ArrayList<>(List.of(Model.Item.user("a")));
        withNull.add(null);
        assertNull(MemoryItems.trySnapshotItems(withNull));
    }

    @Test void snapshotClonesItems() {
        List<Model.Item> source = List.of(Model.Item.user("a"));
        List<Model.Item> snapshot = MemoryItems.snapshotItems(source);
        assertNotSame(source, snapshot, "snapshot is a fresh list");
        assertEquals(source, snapshot);
    }
}
