package io.agenticbox.sandbox.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.manifest.Manifest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalSnapshotsTest {

    @TempDir
    Path tempDir;

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private LocalSnapshots.State state(Path workspace, SnapshotSpec spec, Snapshot snapshot,
                                       String fingerprint, String version) {
        return new LocalSnapshots.State(workspace, Manifest.create(), Set.of(), spec, snapshot,
                fingerprint, version);
    }

    @Test
    void persistCreatesSnapshotDirectoryAndFingerprint() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace"));
        write(workspace.resolve("hello.txt"), "hi");

        LocalSnapshots.PersistResult result = LocalSnapshots.persistLocalSnapshot(
                "UnixLocalSandboxClient", state(workspace, LocalSnapshotSpec.of(tempDir.resolve("snaps").toString()),
                        null, null, null),
                LocalSnapshotSpec.of(tempDir.resolve("snaps").toString()), LocalSnapshots.DIRECT);

        assertNotNull(result.snapshot());
        assertEquals("local", result.snapshot().type());
        assertEquals("hi", Files.readString(Path.of(((LocalSnapshot) result.snapshot()).path())
                .resolve("hello.txt")));
        assertNotNull(result.fingerprint());
        assertEquals(LocalSnapshots.LOCAL_SNAPSHOT_FINGERPRINT_VERSION, result.fingerprint().version());
    }

    @Test
    void noopSpecClearsTheSnapshotAndDoesNotCreateOne() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-noop"));
        write(workspace.resolve("a.txt"), "a");

        LocalSnapshots.PersistResult result = LocalSnapshots.persistLocalSnapshot(
                "UnixLocalSandboxClient",
                state(workspace, NoopSnapshotSpec.instance(), null, null, null),
                NoopSnapshotSpec.instance(), LocalSnapshots.DIRECT);

        assertNull(result.snapshot());
        assertNull(result.fingerprint());
    }

    @Test
    void unknownSpecTypesAreRejected() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-unknown"));
        SnapshotSpec unknown = () -> "weird";

        io.agenticbox.error.UserError error = assertThrows(io.agenticbox.error.UserError.class,
                () -> LocalSnapshots.persistLocalSnapshot("UnixLocalSandboxClient",
                        state(workspace, unknown, null, null, null), unknown, LocalSnapshots.DIRECT));
        assertTrue(error.getMessage().contains("does not support snapshot specs of type \"weird\"."));
    }

    @Test
    void replacingALocalSnapshotDeletesThePreviousDirectory() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-replace"));
        write(workspace.resolve("x.txt"), "x");
        Path snapshots = tempDir.resolve("snaps-replace");

        LocalSnapshots.PersistResult first = LocalSnapshots.persistLocalSnapshot(
                "UnixLocalSandboxClient", state(workspace, LocalSnapshotSpec.of(snapshots.toString()),
                        null, null, null), LocalSnapshotSpec.of(snapshots.toString()), LocalSnapshots.DIRECT);
        Path firstPath = Path.of(((LocalSnapshot) first.snapshot()).path());
        assertTrue(Files.exists(firstPath));

        LocalSnapshots.PersistResult second = LocalSnapshots.persistLocalSnapshot(
                "UnixLocalSandboxClient", state(workspace, LocalSnapshotSpec.of(snapshots.toString()),
                        first.snapshot(), null, null), LocalSnapshotSpec.of(snapshots.toString()),
                LocalSnapshots.DIRECT);

        assertFalse(Files.exists(firstPath));
        assertTrue(Files.exists(Path.of(((LocalSnapshot) second.snapshot()).path())));
    }

    @Test
    void remoteSpecSavesThroughTheStore() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-remote"));
        write(workspace.resolve("r.txt"), "remote");

        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();
        RemoteSnapshotSpec spec = new RemoteSnapshotSpec(null, store, Map.of("k", "v"));

        LocalSnapshots.PersistResult result = LocalSnapshots.persistLocalSnapshot(
                "UnixLocalSandboxClient", state(workspace, spec, null, null, null), spec,
                LocalSnapshots.DIRECT);

        assertNotNull(result.snapshot());
        assertEquals("remote", result.snapshot().type());
        assertTrue(store.exists(result.snapshot().id()));
        assertNotNull(result.fingerprint());
    }

    @Test
    void specSerializationRoundTripsIncludingRemoteStoreReattachment() {
        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();
        Map<String, Object> serializedRemote = LocalSnapshots.serializeLocalSnapshotSpec(
                new RemoteSnapshotSpec("snap-1", store, Map.of("k", "v")));
        assertEquals("remote", serializedRemote.get("type"));
        assertEquals("snap-1", serializedRemote.get("id"));
        assertFalse(serializedRemote.containsKey("store"));

        LocalSandboxSnapshotSpec rehydrated = LocalSnapshots.rehydrateLocalSnapshotSpec(
                serializedRemote, new RemoteSnapshotSpec(null, store, null));
        assertTrue(rehydrated instanceof RemoteSnapshotSpec);
        assertEquals("snap-1", ((RemoteSnapshotSpec) rehydrated).id());
        assertEquals(store, ((RemoteSnapshotSpec) rehydrated).store());

        Map<String, Object> serializedLocal = LocalSnapshots.serializeLocalSnapshotSpec(
                LocalSnapshotSpec.of("/tmp/snaps"));
        assertEquals("local", serializedLocal.get("type"));
        assertEquals("/tmp/snaps", serializedLocal.get("baseDir"));
        LocalSandboxSnapshotSpec localSpec = LocalSnapshots.rehydrateLocalSnapshotSpec(
                serializedLocal, null);
        assertTrue(localSpec instanceof LocalSnapshotSpec);
        assertEquals("/tmp/snaps", ((LocalSnapshotSpec) localSpec).baseDir());

        assertNull(LocalSnapshots.rehydrateLocalSnapshotSpec(null, null));
        assertNull(LocalSnapshots.serializeLocalSnapshotSpec(null));
        assertNull(LocalSnapshots.rehydrateLocalSnapshotSpec(Map.of("type", "unknown"), null));
    }

    @Test
    void fingerprintDetectsWorkspaceChangesForReuseChecks() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-reuse"));
        write(workspace.resolve("f.txt"), "one");
        Path snapshots = tempDir.resolve("snaps-reuse");

        LocalSnapshots.State empty = state(workspace, LocalSnapshotSpec.of(snapshots.toString()),
                null, null, null);
        LocalSnapshots.PersistResult result = LocalSnapshots.persistLocalSnapshot(
                "UnixLocalSandboxClient", empty, LocalSnapshotSpec.of(snapshots.toString()),
                LocalSnapshots.DIRECT);

        LocalSnapshots.State persisted = empty.withSnapshot(result.snapshot())
                .withFingerprint(result.fingerprint());
        assertTrue(LocalSnapshots.canReuseLocalSnapshotWorkspace(persisted));

        write(workspace.resolve("f.txt"), "two");
        assertFalse(LocalSnapshots.canReuseLocalSnapshotWorkspace(persisted));

        // Without a stored fingerprint the workspace can never be reused.
        assertFalse(LocalSnapshots.canReuseLocalSnapshotWorkspace(empty.withSnapshot(result.snapshot())));
    }

    @Test
    void restorableProbesBothLocalAndRemoteSnapshots() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-restorable"));
        write(workspace.resolve("a.txt"), "a");
        Path snapshotPath = Files.createDirectory(tempDir.resolve("snapshot-dir"));
        write(snapshotPath.resolve("a.txt"), "a");

        LocalSnapshot local = new LocalSnapshot("id-1", snapshotPath.toString());
        assertTrue(LocalSnapshots.localSnapshotIsRestorable(
                state(workspace, LocalSnapshotSpec.of(), local, null, null)));

        LocalSnapshot missing = new LocalSnapshot("id-2", tempDir.resolve("nope").toString());
        assertFalse(LocalSnapshots.localSnapshotIsRestorable(
                state(workspace, LocalSnapshotSpec.of(), missing, null, null)));

        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();
        RemoteSnapshotSpec spec = new RemoteSnapshotSpec(null, store, null);
        store.save(new byte[] {1}, "remote-1", null);
        assertTrue(LocalSnapshots.localSnapshotIsRestorable(
                state(workspace, spec, new RemoteSnapshot("remote-1", null), null, null)));
        assertFalse(LocalSnapshots.localSnapshotIsRestorable(
                state(workspace, spec, new RemoteSnapshot("remote-2", null), null, null)));
        // Without a remote store the snapshot cannot be restored.
        assertFalse(LocalSnapshots.localSnapshotIsRestorable(
                state(workspace, LocalSnapshotSpec.of(), new RemoteSnapshot("remote-1", null), null, null)));
    }

    @Test
    void restoreCopiesSnapshotContentsBackIntoTheWorkspace() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-restore"));
        write(workspace.resolve("nested/file.txt"), "before");
        Path snapshots = tempDir.resolve("snaps-restore");

        LocalSnapshots.State empty = state(workspace, LocalSnapshotSpec.of(snapshots.toString()),
                null, null, null);
        LocalSnapshots.PersistResult result = LocalSnapshots.persistLocalSnapshot(
                "UnixLocalSandboxClient", empty, LocalSnapshotSpec.of(snapshots.toString()),
                LocalSnapshots.DIRECT);

        Files.writeString(workspace.resolve("nested/file.txt"), "after");
        write(workspace.resolve("extra.txt"), "extra");

        LocalSnapshots.State restored = LocalSnapshots.restoreLocalSnapshotToWorkspace(
                empty.withSnapshot(result.snapshot()), workspace, null);

        assertEquals("before", Files.readString(workspace.resolve("nested/file.txt")));
        assertFalse(Files.exists(workspace.resolve("extra.txt")));
        assertEquals(workspace, restored.workspaceRootPath());
        assertNotNull(restored.snapshotFingerprint());
        assertEquals(LocalSnapshots.LOCAL_SNAPSHOT_FINGERPRINT_VERSION, restored.snapshotFingerprintVersion());
    }

    @Test
    void restoreThrowsWhenNothingIsRestorable() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-nothing"));
        assertThrows(io.agenticbox.sandbox.error.SandboxSnapshotNotRestorableError.class,
                () -> LocalSnapshots.restoreLocalSnapshotToWorkspace(
                        state(workspace, LocalSnapshotSpec.of(), null, null, null), workspace, null));
    }

    @Test
    void remoteRestoreLoadsTheArchiveBack() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-remote-restore"));
        write(workspace.resolve("keep.txt"), "kept");
        InMemoryRemoteSnapshotStore store = new InMemoryRemoteSnapshotStore();
        RemoteSnapshotSpec spec = new RemoteSnapshotSpec(null, store, null);

        LocalSnapshots.State empty = state(workspace, spec, null, null, null);
        LocalSnapshots.PersistResult result = LocalSnapshots.persistLocalSnapshot(
                "UnixLocalSandboxClient", empty, spec, LocalSnapshots.DIRECT);

        Path target = Files.createDirectory(tempDir.resolve("target-remote"));
        LocalSnapshots.State restored = LocalSnapshots.restoreLocalSnapshotToWorkspace(
                empty.withSnapshot(result.snapshot()), target, null);

        assertEquals("kept", Files.readString(target.resolve("keep.txt")));
        assertEquals(target, restored.workspaceRootPath());
    }

    @Test
    void copyDirectorySkipsExcludedLogicalPaths() throws IOException {
        Path source = Files.createDirectory(tempDir.resolve("copy-source"));
        write(source.resolve("keep.txt"), "keep");
        write(source.resolve("tmp/scratch.txt"), "scratch");
        Path destination = Files.createDirectory(tempDir.resolve("copy-destination"));

        LocalSnapshots.copyDirectory(source, destination, Set.of("tmp"));

        assertTrue(Files.exists(destination.resolve("keep.txt")));
        assertFalse(Files.exists(destination.resolve("tmp")));
    }

    @Test
    void excludedPathsIncludeManifestEphemeralEntries() throws IOException {
        Path workspace = Files.createDirectory(tempDir.resolve("workspace-excluded"));
        LocalSnapshots.State empty = state(workspace, LocalSnapshotSpec.of(), null, null, null);
        assertNotNull(LocalSnapshots.localSnapshotExcludedPaths(empty));

        LocalSnapshots.State withExtra = empty.withExcludedPaths(Set.of("ephemeral"));
        assertEquals(Set.of("ephemeral"), LocalSnapshots.localSnapshotExcludedPaths(withExtra));
        assertTrue(LocalSnapshots.serializeLocalSnapshotSpec(NoopSnapshotSpec.instance())
                instanceof LinkedHashMap);
    }
}
