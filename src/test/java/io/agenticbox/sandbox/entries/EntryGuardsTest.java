package io.agenticbox.sandbox.entries;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports {@code entries/guards.ts}: type guards over the entry union. */
class EntryGuardsTest {

    private static MountEntry mount() {
        return new MountEntry(EntryCommon.empty(), null, "/mnt/data", false, null, "s3", null, null);
    }

    @Test
    void directoryEntriesAreDirectoriesAndDirectoryLike() {
        Entry dir = DirEntry.of(Map.of());
        assertTrue(dir.isDir());
        assertFalse(dir.isGitRepo());
        assertTrue(dir.isDirectoryLikeEntry());
        assertFalse(dir.isMount());
    }

    @Test
    void gitReposAreNotPlainDirectoriesButAreDirectoryLike() {
        Entry repo = new GitRepoEntry(EntryCommon.empty(), "github.com", "openai/agents", "main", null);
        assertTrue(repo.isGitRepo());
        assertFalse(repo.isDir());
        assertTrue(repo.isDirectoryLikeEntry());
        assertFalse(repo.isMount());
    }

    @Test
    void mountsAreDirectoryLikeButNeitherDirNorGitRepo() {
        Entry mount = mount();
        assertTrue(mount.isMount());
        assertFalse(mount.isDir());
        assertFalse(mount.isGitRepo());
        assertTrue(mount.isDirectoryLikeEntry());
    }

    @Test
    void filesAreNotDirectoryLike() {
        Entry file = FileEntry.of("hello");
        assertFalse(file.isDir());
        assertFalse(file.isGitRepo());
        assertFalse(file.isMount());
        assertFalse(file.isDirectoryLikeEntry());
    }
}
