package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxArchiveError;
import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.archive.WorkspaceArchive;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.WorkspaceArchiveOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pins archive-limit enforcement on a live unix-local session: the runtime applies limits through
 * {@code setArchiveLimits}, a later restore keeps them, and an explicit
 * {@link WorkspaceArchiveOptions#of} overrides them for one call. Mirrors {@code hydrateWorkspace}
 * falling back to {@code this.archiveLimits}.
 */
class UnixLocalSandboxArchiveLimitsTest {

    @TempDir Path source;
    @TempDir Path workspace;

    @Test
    void theSessionEnforcesTheLimitsTheRuntimeApplied() throws IOException {
        Files.writeString(source.resolve("a.txt"), "one");
        Files.writeString(source.resolve("b.txt"), "two");
        byte[] archive = WorkspaceArchive.create(source, Set.of());

        var sandbox = UnixLocalSandbox.builder(workspace, Manifest.builder().build()).build();
        sandbox.setArchiveLimits(SandboxArchiveLimits.builder().maxMembers(1L).build());

        assertThrows(SandboxArchiveError.class, () -> sandbox.restoreSnapshot(archive),
                "the applied limit rejects an archive with two members");

        sandbox.restoreSnapshot(archive, WorkspaceArchiveOptions.of(
                SandboxArchiveLimits.builder().maxMembers(10L).build()));
        assertEquals("one", Files.readString(workspace.resolve("a.txt")),
                "an explicit per-call limit overrides the session limit");
        assertTrue(Files.exists(workspace.resolve("b.txt")));
    }

    @Test
    void anUnlimitedRestoreLeavesTheArchiveIntact() throws IOException {
        Files.writeString(source.resolve("only.txt"), "content");
        byte[] archive = WorkspaceArchive.create(source, Set.of());

        var sandbox = UnixLocalSandbox.builder(workspace, Manifest.builder().build()).build();
        sandbox.restoreSnapshot(archive);

        assertEquals("content", Files.readString(workspace.resolve("only.txt")));
    }
}
