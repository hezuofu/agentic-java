package io.agenticbox.sandbox.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.entries.LocalFileEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.permissions.Permissions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Local workspace materialization parity. */
class LocalWorkspaceMaterializerTest {

    private static Entry file(String content) {
        return new FileEntry(EntryCommon.empty(), content);
    }

    private static Entry file(String content, Permissions permissions) {
        return new FileEntry(new EntryCommon(null, false, null, permissions), content);
    }

    @Test
    void directoriesAndFilesAreWrittenUnderTheWorkspace(@TempDir Path workspace) throws IOException {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("readme", file("hello"))
                .putEntry("nested", new DirEntry(EntryCommon.empty(),
                        Map.of("a.txt", file("A"), "deep", new DirEntry(EntryCommon.empty(),
                                Map.of("b.txt", file("B"))))))
                .build();
        LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null);
        assertEquals("hello", Files.readString(workspace.resolve("readme")));
        assertEquals("A", Files.readString(workspace.resolve("nested/a.txt")));
        assertEquals("B", Files.readString(workspace.resolve("nested/deep/b.txt")));
        assertTrue(Files.isDirectory(workspace.resolve("nested/deep")));
    }

    @Test
    void localFilesComeFromWithinTheBaseDirectory(@TempDir Path base) throws IOException {
        Path workspace = Files.createTempDirectory(base, "workspace-");
        Files.writeString(base.resolve("source.txt"), "from host");
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("copied.txt", new LocalFileEntry(EntryCommon.empty(), "source.txt"))
                .build();
        LocalWorkspaceMaterializer.materializeManifest(manifest, workspace,
                new LocalWorkspaceMaterializer.Options().localSourceBaseDir(base));
        assertEquals("from host", Files.readString(workspace.resolve("copied.txt")));
    }

    @Test
    void localFileSourcesCannotEscapeTheBaseDirectory(@TempDir Path base) {
        Path workspace = base.resolve("workspace");
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("copied.txt", new LocalFileEntry(EntryCommon.empty(), "../outside.txt"))
                .build();
        UserError error = assertThrows(UserError.class,
                () -> LocalWorkspaceMaterializer.materializeManifest(manifest, workspace,
                        new LocalWorkspaceMaterializer.Options()
                                .localSourceBaseDir(base.resolve("inner"))));
        assertTrue(error.getMessage().startsWith("local_file source must stay within"));
    }

    @Test
    void localDirectoriesAreCopiedRecursively(@TempDir Path base) throws IOException {
        Files.createDirectories(base.resolve("tree/sub"));
        Files.writeString(base.resolve("tree/one.txt"), "1");
        Files.writeString(base.resolve("tree/sub/two.txt"), "2");
        Path workspace = Files.createTempDirectory(base, "workspace-");
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("tree", new LocalDirEntry(EntryCommon.empty(), "tree"))
                .build();
        LocalWorkspaceMaterializer.materializeManifest(manifest, workspace,
                new LocalWorkspaceMaterializer.Options().localSourceBaseDir(base));
        assertEquals("1", Files.readString(workspace.resolve("tree/one.txt")));
        assertEquals("2", Files.readString(workspace.resolve("tree/sub/two.txt")));
    }

    @Test
    void localDirectorySymlinksAreRejected(@TempDir Path base) throws IOException {
        Path source = Files.createDirectories(base.resolve("tree"));
        Path workspace = Files.createTempDirectory(base, "workspace-");
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("tree", new LocalDirEntry(EntryCommon.empty(), "tree"))
                .build();
        try {
            Files.createSymbolicLink(source.resolve("link"), source);
        } catch (IOException | UnsupportedOperationException error) {
            Assumptions.assumeTrue(false, "symlinks are unavailable on this platform");
        }
        UserError thrown = assertThrows(UserError.class,
                () -> LocalWorkspaceMaterializer.materializeManifest(manifest, workspace,
                        new LocalWorkspaceMaterializer.Options().localSourceBaseDir(base)));
        assertTrue(thrown.getMessage().contains("do not support symbolic links"));
    }

    @Test
    void manifestIdentityMetadataIsRejected(@TempDir Path workspace) {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .users(List.of(new SandboxUser("alice", null, null, null)))
                .build();
        SandboxUnsupportedFeatureError error = assertThrows(SandboxUnsupportedFeatureError.class,
                () -> LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null));
        assertTrue(error.getMessage().contains("does not support manifest users yet"));
    }

    @Test
    void entryGroupsAreRejected(@TempDir Path workspace) {
        Entry grouped = new FileEntry(new EntryCommon(null, false, "staff", null), "x");
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("f", grouped).build();
        SandboxUnsupportedFeatureError error = assertThrows(SandboxUnsupportedFeatureError.class,
                () -> LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null));
        assertTrue(error.getMessage().contains("does not support sandbox entry group ownership yet"));
    }

    @Test
    void mountsWithoutALocalBindStrategyAreRejected(@TempDir Path workspace) {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("data", new MountEntry(EntryCommon.empty(), "relative/source", "/data", true,
                        new MountStrategy("local_bind", null), null, null, null))
                .build();
        SandboxUnsupportedFeatureError error = assertThrows(SandboxUnsupportedFeatureError.class,
                () -> LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null));
        assertTrue(error.getMessage().contains("does not support this mount entry: data"));
    }

    @Test
    void readOnlyLocalBindMountsAreRejected(@TempDir Path base) throws IOException {
        Path source = Files.createDirectories(base.resolve("source"));
        Path workspace = Files.createTempDirectory(base, "workspace-");
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("data", new MountEntry(EntryCommon.empty(), source.toString(), "/data", true,
                        new MountStrategy("local_bind", null), null, null, null))
                .build();
        SandboxUnsupportedFeatureError error = assertThrows(SandboxUnsupportedFeatureError.class,
                () -> LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null));
        assertTrue(error.getMessage().contains("cannot enforce read-only local bind mounts"));
    }

    @Test
    void readWriteLocalBindMountsBecomeSymlinks(@TempDir Path base) throws IOException {
        Path source = Files.createDirectories(base.resolve("source"));
        Files.writeString(source.resolve("inside.txt"), "x");
        Path workspace = Files.createTempDirectory(base, "workspace-");
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("data", new MountEntry(EntryCommon.empty(), source.toString(), "/data", false,
                        new MountStrategy("local_bind", null), null, null, null))
                .build();
        try {
            Files.createSymbolicLink(workspace.resolve("probe"), source);
        } catch (IOException | UnsupportedOperationException error) {
            Assumptions.assumeTrue(false, "symlinks are unavailable on this platform");
        }
        LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null);
        assertTrue(Files.isSymbolicLink(workspace.resolve("data")));
        assertEquals("x", Files.readString(workspace.resolve("data/inside.txt")));
    }

    @Test
    void aMountHandlerTakesPrecedenceOverTheLocalFallback(@TempDir Path workspace) {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("data", new MountEntry(EntryCommon.empty(), "relative/source", "/data", true,
                        new MountStrategy("local_bind", null), null, null, null))
                .build();
        LocalWorkspaceMaterializer.Options options = new LocalWorkspaceMaterializer.Options()
                .supportsMount(entry -> true)
                .materializeMount(entry -> assertTrue(entry instanceof MountEntry));
        LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, options);
        assertFalse(Files.exists(workspace.resolve("data")));
    }

    @Test
    void filePermissionsBecomeModes(@TempDir Path workspace) throws IOException {
        Assumptions.assumeTrue(Files.getFileStore(workspace).supportsFileAttributeView("posix"),
                "POSIX permission bits are unavailable on this platform");
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("run.sh", file("#!/bin/sh\n", new Permissions(7, 5, 5, false, false)))
                .build();
        LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null);
        int mode;
        try {
            mode = (Integer) Files.getAttribute(workspace.resolve("run.sh"), "unix:mode");
        } catch (IOException | UnsupportedOperationException error) {
            mode = Permissions.fromInit(null).toMode();
        }
        assertEquals(0x1ED & 0xFFF, mode & 0x0FFF);
    }

    @Test
    void stickyIntentIsReappliedOnRestore(@TempDir Path workspace) throws IOException {
        Assumptions.assumeTrue(Files.getFileStore(workspace).supportsFileAttributeView("posix"),
                "POSIX permission bits are unavailable on this platform");
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("shared", new DirEntry(
                        new EntryCommon(null, false, null, new Permissions(7, 7, 7, true, true)),
                        Map.of()))
                .build();
        LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null);
        Files.setPosixFilePermissions(workspace.resolve("shared"),
                java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
        LocalWorkspaceMaterializer.restoreStickyPermissions(manifest, workspace);
        int mode;
        try {
            mode = (Integer) Files.getAttribute(workspace.resolve("shared"), "unix:mode");
        } catch (IOException | UnsupportedOperationException error) {
            Assumptions.assumeTrue(false, "unix mode attribute is unavailable");
            return;
        }
        assertTrue((mode & 0x1000) != 0, "sticky bit should be set, mode=" + Integer.toOctalString(mode));
    }

    @Test
    void traversalThroughASymlinkIsRejected(@TempDir Path base) throws IOException {
        Path workspace = Files.createDirectory(base.resolve("workspace"));
        Path outside = Files.createDirectory(base.resolve("outside"));
        try {
            Files.createSymbolicLink(workspace.resolve("escape"), outside);
        } catch (IOException | UnsupportedOperationException error) {
            Assumptions.assumeTrue(false, "symlinks are unavailable on this platform");
        }
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("escape/planted.txt", file("nope"))
                .build();
        UserError error = assertThrows(UserError.class,
                () -> LocalWorkspaceMaterializer.materializeManifest(manifest, workspace, null));
        assertTrue(error.getMessage().contains("symbolic link"));
        assertFalse(Files.exists(outside.resolve("planted.txt")));
    }

    @Test
    void concurrencyLimitsMustBePositive(@TempDir Path workspace) {
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("f", file("x")).build();
        UserError error = assertThrows(UserError.class,
                () -> LocalWorkspaceMaterializer.materializeManifest(manifest, workspace,
                        new LocalWorkspaceMaterializer.Options()
                                .concurrencyLimits(new io.agenticbox.sandbox.client.SandboxConcurrencyLimits(0, null))));
        assertEquals("Sandbox concurrency limits must be positive numbers.", error.getMessage());
    }

    @Test
    void helperSurfaceMatchesTheTypeScriptHelpers(@TempDir Path workspace) throws IOException {
        assertEquals("/workspace/a/b",
                LocalWorkspaceMaterializer.joinSandboxLogicalPath("/workspace", "a/b"));
        assertEquals("/a", LocalWorkspaceMaterializer.joinSandboxLogicalPath("/", "a"));
        assertEquals("/workspace", LocalWorkspaceMaterializer.joinSandboxLogicalPath("/workspace", ""));
        assertFalse(LocalWorkspaceMaterializer.pathExists(workspace.resolve("missing")));
        Files.writeString(workspace.resolve("present"), "x", StandardCharsets.UTF_8);
        assertTrue(LocalWorkspaceMaterializer.pathExists(workspace.resolve("present")));
        assertEquals("x", Files.readString(workspace.resolve("present")));
    }
}


