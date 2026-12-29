package io.agenticbox.utils;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TestingSnapshotsTest {

    @Test
    void mapSnapshotIsDetached() {
        Map<String, Object> source = new HashMap<>();
        source.put("k", List.of(1, 2));
        Map<String, Object> snapshot = (Map<String, Object>) TestingSnapshots.snapshot(source);
        assertNotSame(source, snapshot);
        ((List<Object>) snapshot.get("k")).set(0, 99);
        assertEquals(1, ((List<Object>) source.get("k")).get(0));
    }

    @Test
    void byteArraySnapshotIsCloned() {
        byte[] source = new byte[]{1, 2, 3};
        byte[] snapshot = (byte[]) TestingSnapshots.snapshot(source);
        assertNotSame(source, snapshot);
        snapshot[0] = 9;
        assertEquals(1, source[0]);
    }

    @Test
    void jsonNodeSnapshotIsDetached() {
        var source = JsonNodeFactory.instance.objectNode().put("a", 1);
        var snapshot = (com.fasterxml.jackson.databind.JsonNode) TestingSnapshots.snapshot(source);
        assertNotSame(source, snapshot);
        ((com.fasterxml.jackson.databind.node.ObjectNode) snapshot).put("a", 2);
        assertEquals(1, source.get("a").asInt());
    }

    @Test
    void cyclesArePreserved() {
        Map<String, Object> node = new HashMap<>();
        node.put("name", "root");
        node.put("self", node);
        Map<String, Object> snapshot = (Map<String, Object>) TestingSnapshots.snapshot(node);
        assertSame(snapshot, snapshot.get("self"));
    }

    @Test
    void sharedReferencesArePreserved() {
        List<Object> shared = new ArrayList<>();
        shared.add(1);
        List<Object> source = new ArrayList<>();
        source.add(shared);
        source.add(shared);
        List<Object> snapshot = (List<Object>) TestingSnapshots.snapshot(source);
        assertSame(snapshot.get(0), snapshot.get(1));
    }

    @Test
    void opaqueObjectsKeepIdentity() {
        Object opaque = new Object();
        assertSame(opaque, TestingSnapshots.snapshot(opaque));
        assertNull(TestingSnapshots.snapshot(null));
    }
}
