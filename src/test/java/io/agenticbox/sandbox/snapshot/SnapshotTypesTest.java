package io.agenticbox.sandbox.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports the local/remote snapshot shapes and their union types. */
class SnapshotTypesTest {

    @Test
    void remoteSnapshotsCarryStoreMetadata() {
        RemoteSnapshot snapshot = new RemoteSnapshot("snap-1", Map.of("region", "eu"));
        assertEquals("snap-1", snapshot.id());
        assertEquals("remote", snapshot.type());
        assertEquals("eu", snapshot.metadata().get("region"));
        assertTrue(snapshot instanceof LocalSandboxSnapshot);
        assertThrows(IllegalArgumentException.class, () -> new RemoteSnapshot("", null));
    }

    @Test
    void remoteSnapshotSpecsRequireAStore() {
        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();
        RemoteSnapshotSpec spec = RemoteSnapshotSpec.of(store);
        assertEquals("remote", spec.type());
        assertNull(spec.id());
        assertNull(spec.metadata());
        assertSame(store, spec.store());
        assertThrows(NullPointerException.class, () -> new RemoteSnapshotSpec(null, null, null));
    }

    @Test
    void localSnapshotsCarryAPath() {
        LocalSnapshot snapshot = new LocalSnapshot("snap-2", "/var/snapshots/snap-2");
        assertEquals("local", snapshot.type());
        assertEquals("/var/snapshots/snap-2", snapshot.path());
        assertThrows(IllegalArgumentException.class, () -> new LocalSnapshot("snap-2", " "));
    }

    @Test
    void localSnapshotSpecsAllowADefaultBaseDir() {
        assertNull(LocalSnapshotSpec.of().baseDir());
        assertEquals("/tmp/snaps", LocalSnapshotSpec.of("/tmp/snaps").baseDir());
        assertEquals("local", LocalSnapshotSpec.of().type());
    }

    @Test
    void noopSpecJoinsTheLocalUnion() {
        assertSame(NoopSnapshotSpec.instance(), NoopSnapshotSpec.instance());
        assertEquals("noop", NoopSnapshotSpec.instance().type());
        assertTrue(NoopSnapshotSpec.instance() instanceof LocalSandboxSnapshotSpec);
        assertTrue(NoopSnapshotSpec.isNoop(NoopSnapshotSpec.instance()));
    }

    @Test
    void unionMembersAreTheDocumentedOnes() {
        assertTrue(LocalSnapshotSpec.of() instanceof LocalSandboxSnapshotSpec);
        assertTrue(RemoteSnapshotSpec.of(new InMemoryRemoteSnapshotStore())
                instanceof LocalSandboxSnapshotSpec);
        assertTrue(new LocalSnapshot("id", "/p") instanceof LocalSandboxSnapshot);
    }
}
