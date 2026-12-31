package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateVersions;
import io.agenticbox.sandbox.snapshot.LocalSnapshotSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runtime resume path of the unix-local client. */
class UnixLocalSandboxClientResumeTest {

    private static UnixLocalSandboxClient client(Path base) {
        return new UnixLocalSandboxClient(UnixLocalSandboxClientOptions.builder()
                .workspaceBaseDir(base)
                .snapshot(LocalSnapshotSpec.of(base.resolve("snapshots").toString()))
                .build());
    }

    private static SandboxSessionStateEnvelope envelopeOf(Map<String, Object> record) {
        @SuppressWarnings("unchecked")
        Map<String, Object> manifestRecord = (Map<String, Object>) record.get("manifest");
        @SuppressWarnings("unchecked")
        Map<String, Object> providerState = new LinkedHashMap<>(record);
        return new SandboxSessionStateEnvelope(
                SandboxSessionStateVersions.CURRENT,
                UnixLocalSandboxClient.BACKEND_ID,
                false,
                manifestRecord,
                record.get("snapshot"),
                (String) record.get("snapshotFingerprint"),
                (String) record.get("snapshotFingerprintVersion"),
                true,
                Map.of(),
                providerState);
    }

    @Test
    void resumeReattachesAnExistingWorkspace(@TempDir Path base) throws IOException {
        UnixLocalSandboxClient client = client(base);
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(
                        Manifest.builder().root("/workspace").build()));
        created.session().writeFile("/workspace/keep.txt", "kept".getBytes(StandardCharsets.UTF_8));
        Map<String, Object> record = client.serializeSessionState(created.state());
        created.session().close();

        SandboxSession resumed = client.resume(new SandboxResumeClient.ResumeArgs(
                envelopeOf(record), created.state().manifest()));
        try {
            assertEquals("kept", new String(resumed.readFile("/workspace/keep.txt", 0),
                    StandardCharsets.UTF_8));
        } finally {
            resumed.close();
        }
    }

    @Test
    void resumeRestoresAWorkspaceThatDisappeared(@TempDir Path base) throws IOException {
        UnixLocalSandboxClient client = client(base);
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(
                        Manifest.builder().root("/workspace").build()));
        created.session().writeFile("/workspace/gone.txt", "restored".getBytes(StandardCharsets.UTF_8));
        Map<String, Object> record = client.serializeSessionState(created.state());
        Path original = created.state().workspaceRootPath();
        created.session().close();
        deleteTree(original);

        SandboxSession resumed = client.resume(new SandboxResumeClient.ResumeArgs(
                envelopeOf(record), created.state().manifest()));
        try {
            assertEquals("restored", new String(resumed.readFile("/workspace/gone.txt", 0),
                    StandardCharsets.UTF_8));
        } finally {
            resumed.close();
        }
    }

    @Test
    void resumeWithoutARestorableSnapshotReportsTheReferenceMessage(@TempDir Path base) throws IOException {
        UnixLocalSandboxClient client = client(base);
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(
                        Manifest.builder().root("/workspace").build()));
        Map<String, Object> record = new LinkedHashMap<>(client.serializeSessionState(created.state()));
        // No snapshot means a missing workspace cannot be rebuilt.
        record.remove("snapshot");
        record.remove("snapshotFingerprint");
        record.remove("snapshotFingerprintVersion");
        Path root = created.state().workspaceRootPath();
        created.session().close();
        deleteTree(root);

        UserError error = assertThrows(UserError.class, () -> client.resume(
                new SandboxResumeClient.ResumeArgs(envelopeOf(record), created.state().manifest())));
        assertEquals("UnixLocal sandbox workspace is unavailable and no local snapshot could be restored.",
                error.getMessage());
    }

    @Test
    void resumeRefusesStateFromAnotherBackend(@TempDir Path base) {
        UnixLocalSandboxClient client = client(base);
        SandboxSessionStateEnvelope envelope = new SandboxSessionStateEnvelope(
                SandboxSessionStateVersions.CURRENT, "docker", false,
                Map.of("version", 1, "root", "/workspace"), null, null, null, true, Map.of(), Map.of());
        UserError error = assertThrows(UserError.class,
                () -> client.resume(new SandboxResumeClient.ResumeArgs(envelope, Manifest.create())));
        assertTrue(error.getMessage().contains("cannot resume state for backend \"docker\""),
                error.getMessage());
    }

    @Test
    void resumeUsesTheTrustedManifestNotThePersistedOne(@TempDir Path base) {
        UnixLocalSandboxClient client = client(base);
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(
                        Manifest.builder().root("/workspace").build()));
        created.session().writeFile("/workspace/a.txt", "a".getBytes(StandardCharsets.UTF_8));
        Map<String, Object> record = client.serializeSessionState(created.state());
        created.session().close();

        Manifest trusted = Manifest.builder().root("/workspace").build();
        assertNotEquals(record.get("manifest"), null);
        SandboxSession resumed = client.resume(new SandboxResumeClient.ResumeArgs(
                envelopeOf(record), trusted));
        try {
            assertTrue(resumed.exists("/workspace/a.txt"));
        } finally {
            resumed.close();
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException error) {
                    throw new AssertionError(error);
                }
            });
        }
    }
}

