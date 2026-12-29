package io.agenticbox.sandbox.snapshot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class InMemoryRemoteSnapshotStoreTest {

    @Test
    void savesAndLoads() {
        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();
        RemoteSnapshotStore.SaveResult saved = store.save(new byte[]{1, 2, 3}, "snap-1", null);
        assertEquals("snap-1", saved.id());
        RemoteSnapshotStore.LoadResult loaded = store.load("snap-1");
        assertArrayEquals(new byte[]{1, 2, 3}, loaded.data());
        assertTrue(store.exists("snap-1"));
    }
}
