package io.agenticbox.sandbox.snapshot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Remote snapshot argument shapes and their positional delegation, mirroring snapshot.ts. */
class RemoteSnapshotArgsTest {

    @Test
    void saveArgsWithoutAnIdLetTheStoreAssignOne() {
        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();

        RemoteSnapshotStore.SaveResult result =
            store.save(RemoteSnapshotSaveArgs.of(new byte[] {1, 2}, null));

        assertTrue(result.id() != null && !result.id().isBlank());
        assertNull(result.metadata());
        assertTrue(store.exists(RemoteSnapshotLoadArgs.of(result.id())));
    }

    @Test
    void saveArgsKeepADefensiveCopyOfThePayload() {
        byte[] payload = {1, 2, 3};
        RemoteSnapshotSaveArgs args = new RemoteSnapshotSaveArgs("snap", payload, Map.of("k", "v"));
        payload[0] = 9;

        assertArrayEquals(new byte[] {1, 2, 3}, args.data());
        args.data()[0] = 7;
        assertArrayEquals(new byte[] {1, 2, 3}, args.data());
    }

    @Test
    void saveAndLoadRoundTripThroughTheStore() {
        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("origin", "test");

        store.save(new RemoteSnapshotSaveArgs("snap-1", new byte[] {4, 5}, metadata));
        RemoteSnapshotStore.LoadResult loaded = store.load(RemoteSnapshotLoadArgs.of("snap-1"));

        assertArrayEquals(new byte[] {4, 5}, loaded.data());
        assertEquals("test", loaded.metadata().orElseThrow().get("origin"));
    }

    @Test
    void deleteAndExistsTakeTheSameLoadArgsShape() {
        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();
        store.save(new RemoteSnapshotSaveArgs("snap-2", new byte[] {1}, null));

        assertTrue(store.exists(RemoteSnapshotLoadArgs.of("snap-2")));
        store.delete(RemoteSnapshotDeleteArgs.of("snap-2"));
        assertFalse(store.exists(RemoteSnapshotLoadArgs.of("snap-2")));
    }

    @Test
    void blankIdsAreRejectedOnTheArgRecords() {
        assertEquals("Snapshot id must be non-empty.",
            assertThrows(IllegalArgumentException.class, () -> RemoteSnapshotLoadArgs.of(" ")).getMessage());
        assertThrows(IllegalArgumentException.class, () -> new RemoteSnapshotLoadArgs(null));
        assertThrows(IllegalArgumentException.class, () -> RemoteSnapshotDeleteArgs.of(""));
    }

    @Test
    void saveArgsRequireAPayload() {
        assertThrows(IllegalArgumentException.class,
            () -> new RemoteSnapshotSaveArgs("snap", null, null));
    }
}
