package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExposedPortEndpoint;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Unix-local client option/state parity. */
class UnixLocalSandboxOptionsTest {

    private static Manifest manifest() {
        return Manifest.builder().root("/workspace").build();
    }

    @Test
    void defaultsCarryNoOptions() {
        UnixLocalSandboxClientOptions options = UnixLocalSandboxClientOptions.defaults();
        assertNull(options.fileIOProtection());
        assertNull(options.workspaceBaseDir());
        assertNull(options.snapshot());
        assertNull(options.defaultShell());
        assertTrue(options.exposedPorts().isEmpty());
        assertNull(options.concurrencyLimits());
        assertNull(options.archiveLimits());
        assertTrue(options.extra().isEmpty());
    }

    @Test
    void fromMapReadsKnownKeysAndKeepsTheRest() {
        UnixLocalSandboxClientOptions options = UnixLocalSandboxClientOptions.fromMap(Map.of(
                "fileIOProtection", "required",
                "workspaceBaseDir", "/tmp/base",
                "defaultShell", "/bin/zsh",
                "exposedPorts", List.of(8080, 8080, 9090),
                "concurrencyLimits", SandboxConcurrencyLimits.manifestEntries(4),
                "unknownKey", "kept"));
        assertEquals(LocalFileIoProtection.REQUIRED, options.fileIOProtection());
        assertEquals(Path.of("/tmp/base"), options.workspaceBaseDir());
        assertEquals("/bin/zsh", options.defaultShell());
        assertEquals(List.of(8080, 8080, 9090), options.exposedPorts());
        assertEquals(4, options.concurrencyLimits().manifestEntries());
        assertEquals("kept", options.extra().get("unknownKey"));
        assertFalse(options.extra().containsKey("defaultShell"));
    }

    @Test
    void valuesOfTheWrongShapeAreIgnored() {
        UnixLocalSandboxClientOptions options = UnixLocalSandboxClientOptions.fromMap(Map.of(
                "fileIOProtection", 42,
                "workspaceBaseDir", 42,
                "defaultShell", List.of("nope")));
        assertNull(options.fileIOProtection());
        assertNull(options.workspaceBaseDir());
        assertNull(options.defaultShell());
    }

    @Test
    void createArgsWinOverConstructorOptions() {
        UnixLocalSandboxClientOptions base = UnixLocalSandboxClientOptions.builder()
                .defaultShell("/bin/bash")
                .workspaceBaseDir(Path.of("/base"))
                .exposedPorts(List.of(3000))
                .build();
        UnixLocalSandboxClientOptions merged = base.mergedWith(
                SandboxClientOptions.of(Map.of("defaultShell", "/bin/sh",
                        "exposedPorts", List.of(5000))),
                null,
                SandboxConcurrencyLimits.localDirFiles(7),
                SandboxArchiveLimits.builder().maxMembers(3L).build());
        assertEquals("/bin/sh", merged.defaultShell());
        assertEquals(Path.of("/base"), merged.workspaceBaseDir());
        assertEquals(List.of(5000), merged.exposedPorts());
        assertEquals(7, merged.concurrencyLimits().localDirFiles());
        assertEquals(3L, merged.archiveLimits().maxMembers());
    }

    @Test
    void aCreateSnapshotReplacesTheConfiguredSnapshot() {
        UnixLocalSandboxClientOptions base = UnixLocalSandboxClientOptions.builder().build();
        io.agenticbox.sandbox.snapshot.SnapshotSpec spec = () -> "local";
        UnixLocalSandboxClientOptions merged = base.mergedWith(SandboxClientOptions.empty(), spec,
                null, null);
        assertSame(spec, merged.snapshot());
    }

    @Test
    void stateExposesTheManifestAndWorkspace() {
        UnixLocalSandboxSessionState state = UnixLocalSandboxSessionState.created(
                manifest(), Path.of("/tmp/ws"), Map.of("A", "1"), null, List.of(8080));
        assertSame(state.manifest(), manifestOrNull(state));
        assertEquals(Path.of("/tmp/ws"), state.workspaceRootPath());
        assertTrue(state.workspaceRootOwned());
        assertEquals(Map.of("A", "1"), state.environment());
        assertEquals(List.of(8080), state.configuredExposedPorts());
        assertNull(state.snapshot());
        assertTrue(state.exposedPorts().isEmpty());
        assertNull(state.workspaceReady());
    }

    private static Manifest manifestOrNull(UnixLocalSandboxSessionState state) {
        return state.manifest();
    }

    @Test
    void copiesCanBeMovedAndSnapshotted() {
        UnixLocalSandboxSessionState state = UnixLocalSandboxSessionState.created(
                manifest(), Path.of("/tmp/ws"), Map.of(), null, List.of());
        UnixLocalSandboxSessionState moved = state.withWorkspace(Path.of("/tmp/ws2"), false);
        assertEquals(Path.of("/tmp/ws2"), moved.workspaceRootPath());
        assertFalse(moved.workspaceRootOwned());
        io.agenticbox.sandbox.snapshot.Snapshot snapshot = new io.agenticbox.sandbox.snapshot.Snapshot() {
            @Override public String id() {
                return "snap-1";
            }

            @Override public String type() {
                return "local";
            }
        };
        UnixLocalSandboxSessionState restored = moved.withSnapshot(snapshot, "fp", "v1");
        assertSame(snapshot, restored.snapshot());
        assertEquals("fp", restored.snapshotFingerprint());
        assertEquals("v1", restored.snapshotFingerprintVersion());
    }

    @Test
    void exposedPortsAreNormalisedAndDeduplicated() {
        assertEquals(List.of(8080, 9090),
                UnixLocalSandboxSessionState.normalizeExposedPorts(List.of(8080, 8080, 9090)));
        assertEquals(List.of(), UnixLocalSandboxSessionState.normalizeExposedPorts(null));
        UserError error = assertThrows(UserError.class,
                () -> UnixLocalSandboxSessionState.normalizeExposedPorts(List.of(0)));
        assertEquals("Exposed ports must be integers between 1 and 65535.", error.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> UnixLocalSandboxSessionState.normalizeExposedPorts(
                        java.util.Arrays.asList((Integer) null)));
    }

    @Test
    void resolvedPortEndpointsStayAvailableOnTheState() {
        UnixLocalSandboxSessionState state = new UnixLocalSandboxSessionState(manifest(),
                Path.of("/tmp/ws"), true, Map.of(), null, null, null, null, List.of(8080),
                Map.of("8080", new ExposedPortEndpoint("127.0.0.1", 8080)));
        assertEquals("127.0.0.1", state.exposedPorts().get("8080").host());
    }

    @Test
    void aStateWithoutManifestOrWorkspaceIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new UnixLocalSandboxSessionState(null, Path.of("/tmp/ws"), true, Map.of(),
                        null, null, null, null, List.of(), Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new UnixLocalSandboxSessionState(manifest(), null, true, Map.of(),
                        null, null, null, null, List.of(), Map.of()));
    }
}

