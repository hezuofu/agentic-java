package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.snapshot.LocalSnapshots;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Unix-local client create parity. */
class UnixLocalSandboxClientTest {

    @Test
    void createMaterializesTheManifestAndReturnsState(@TempDir Path base) {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("hello.txt", new FileEntry(EntryCommon.empty(), "hi"))
                .build();
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder().workspaceBaseDir(base).build());
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(manifest));

        assertEquals(UnixLocalSandboxClient.BACKEND_ID, client.backendId());
        assertEquals(base, created.state().workspaceRootPath().getParent());
        assertEquals("hi", new String(created.session().readFile("/workspace/hello.txt", 0),
                StandardCharsets.UTF_8));
        assertTrue(Files.exists(created.state().workspaceRootPath().resolve("hello.txt")));
        // The session is closed by the caller; closing here keeps the temp tree clean.
        created.session().close();
    }

    @Test
    void exposedPortsAreNormalizedFromOptions(@TempDir Path base) {
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder()
                        .workspaceBaseDir(base)
                        .exposedPorts(List.of(8080, 8080))
                        .build());
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(Manifest.create()));
        assertEquals(List.of(8080), created.state().configuredExposedPorts());
        created.session().close();
    }

    @Test
    void nestedDirectoriesFromTheManifestAreWritableThroughTheSession(@TempDir Path base)
            throws IOException {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("dir", new io.agenticbox.sandbox.entries.DirEntry(EntryCommon.empty(),
                        Map.of("inner.txt", new FileEntry(EntryCommon.empty(), "inner"))))
                .build();
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder().workspaceBaseDir(base).build());
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(manifest));
        created.session().writeFile("/workspace/dir/added.txt", "added".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals("added".getBytes(StandardCharsets.UTF_8),
                created.session().readFile("/workspace/dir/added.txt", 0));
        assertEquals("inner",
                Files.readString(created.state().workspaceRootPath().resolve("dir/inner.txt")));
        created.session().close();
    }

    @Test
    void serializeAndDeserializeRoundTripTheState(@TempDir Path base) {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("hello.txt", new FileEntry(EntryCommon.empty(), "hi"))
                .build();
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder()
                        .workspaceBaseDir(base)
                        .snapshot(io.agenticbox.sandbox.snapshot.LocalSnapshotSpec.of(
                                base.resolve("snapshots").toString()))
                        .build());
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(manifest));
        created.session().close();

        Map<String, Object> serialized = client.serializeSessionState(created.state());
        assertNotNull(serialized.get("manifest"));
        assertEquals(created.state().workspaceRootPath().toString(), serialized.get("workspaceRootPath"));
        assertNotNull(serialized.get("snapshot"));
        assertNotNull(serialized.get("snapshotFingerprint"));
        assertEquals(LocalSnapshots.LOCAL_SNAPSHOT_FINGERPRINT_VERSION,
                serialized.get("snapshotFingerprintVersion"));

        UnixLocalSandboxSessionState restored = client.deserializeSessionState(serialized);
        assertEquals(created.state().workspaceRootPath(), restored.workspaceRootPath());
        assertEquals(created.state().manifest().root(), restored.manifest().root());
        assertTrue(restored.snapshot() instanceof io.agenticbox.sandbox.snapshot.LocalSnapshot);
        // The created state has no fingerprint yet; serializing persists it.
        assertNotNull(restored.snapshotFingerprint());
    }

    @Test
    void resumeReusesTheWorkspaceWhenTheFingerprintStillMatches(@TempDir Path base) throws IOException {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("keep.txt", new FileEntry(EntryCommon.empty(), "keep"))
                .build();
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder()
                        .workspaceBaseDir(base)
                        .snapshot(io.agenticbox.sandbox.snapshot.LocalSnapshotSpec.of(
                                base.resolve("snapshots").toString()))
                        .build());
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(manifest));
        created.session().close();

        Map<String, Object> serialized = client.serializeSessionState(created.state());
        UnixLocalSandboxSessionState state = client.deserializeSessionState(serialized);
        UnixLocalSandboxClient.CreatedSession resumed = client.resumeWithState(state);

        assertEquals(created.state().workspaceRootPath(), resumed.state().workspaceRootPath());
        assertEquals("keep", new String(resumed.session().readFile("/workspace/keep.txt", 0),
                StandardCharsets.UTF_8));
        resumed.session().close();
    }

    @Test
    void resumeRestoresTheSnapshotWhenTheWorkspaceIsGone(@TempDir Path base) throws IOException {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("restore.txt", new FileEntry(EntryCommon.empty(), "restored"))
                .build();
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder()
                        .workspaceBaseDir(base)
                        .snapshot(io.agenticbox.sandbox.snapshot.LocalSnapshotSpec.of(
                                base.resolve("snapshots").toString()))
                        .build());
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(manifest));
        created.session().close();

        Map<String, Object> serialized = client.serializeSessionState(created.state());
        UnixLocalSandboxSessionState state = client.deserializeSessionState(serialized);

        // Remove the workspace so resume has to restore from the snapshot.
        Path workspace = created.state().workspaceRootPath();
        deleteRecursively(workspace);

        UnixLocalSandboxClient.CreatedSession resumed = client.resumeWithState(state);
        assertFalse(resumed.state().workspaceRootPath().equals(workspace));
        assertEquals("restored", new String(resumed.session().readFile("/workspace/restore.txt", 0),
                StandardCharsets.UTF_8));
        resumed.session().close();
    }

    @Test
    void resumeFailsWhenTheWorkspaceIsGoneAndNoSnapshotExists(@TempDir Path base) {
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder().workspaceBaseDir(base).build());
        UnixLocalSandboxSessionState state = UnixLocalSandboxSessionState.created(Manifest.create(),
                base.resolve("missing-workspace"), Map.of(), null, List.of());
        UserError error = assertThrows(UserError.class, () -> client.resume(state));
        assertTrue(error.getMessage().contains("no local snapshot could be restored"));
    }

    @Test
    void resumeRejectsPathGrantsWithHostPath(@TempDir Path base) {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("hello.txt", new FileEntry(EntryCommon.empty(), "hi"))
                .extraPathGrants(List.of(new io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit(
                        "/workspace/ext", base.resolve("ext").toString(), false, null)))
                .build();
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder().workspaceBaseDir(base).build());
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(manifest));
        created.session().close();
        io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError error =
                assertThrows(io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError.class,
                        () -> client.serializeSessionState(created.state()));
        assertTrue(error.getMessage().contains("does not support path grant hostPath"));
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        if (Files.isDirectory(path)) {
            try (var stream = Files.list(path)) {
                for (Path entry : stream.toList()) {
                    deleteRecursively(entry);
                }
            }
        }
        Files.deleteIfExists(path);
    }
}






