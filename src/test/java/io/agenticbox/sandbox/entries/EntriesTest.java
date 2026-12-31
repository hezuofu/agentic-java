package io.agenticbox.sandbox.entries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Entry factory helpers mirror {@code entries/factories.ts}. */
class EntriesTest {

    @Test
    void dirFactoriesCarryChildrenAndType() {
        DirEntry empty = Entries.dir();
        assertEquals("dir", empty.type());
        assertTrue(empty.children().isEmpty());

        DirEntry nested = Entries.dir(Map.of("README.md", Entries.file("hi")));
        assertEquals(1, nested.children().size());
        assertEquals("file", nested.children().get("README.md").type());

        EntryCommon common = new EntryCommon("docs", true, "staff", null);
        DirEntry withCommon = Entries.dir(common, Map.of());
        assertEquals("docs", withCommon.description());
        assertTrue(withCommon.ephemeral());
    }

    @Test
    void fileAndLocalFactoriesSetTheirTypes() {
        assertEquals("file", Entries.file("body").type());
        assertEquals("body", Entries.file("body").content());
        assertEquals("local_file", Entries.localFile("host/a.txt").type());
        assertEquals("host/a.txt", Entries.localFile("host/a.txt").src());
        assertEquals("local_dir", Entries.localDir("host/dir").type());
        assertEquals("host/dir", Entries.localDir("host/dir").src());
    }

    @Test
    void gitRepoFactoriesFillOptionalParts() {
        GitRepoEntry bare = Entries.gitRepo("org/repo");
        assertEquals("git_repo", bare.type());
        assertEquals("org/repo", bare.repo());
        assertNull(bare.host());
        assertNull(bare.ref());

        GitRepoEntry full = Entries.gitRepo("github.com", "org/repo", "main", "src");
        assertEquals("github.com", full.host());
        assertEquals("main", full.ref());
        assertEquals("src", full.subpath());
    }

    @Test
    void mountFactoriesDefaultTheOptionalFields() {
        MountEntry empty = Entries.mount();
        assertEquals("mount", empty.type());
        assertTrue(empty.fields().isEmpty());
        assertTrue(empty.config().isEmpty());

        MountEntry partial = Entries.mount("bucket", "/data", "s3");
        assertEquals("s3", partial.provider());
        assertEquals("/data", partial.mountPath());
        assertNull(partial.readOnly());
    }

    @Test
    void strategyFactoriesConvertToGenericStrategies() {
        assertEquals("in_container",
            Entries.inContainerMountStrategy().toMountStrategy().type());
        assertEquals("rclone",
            Entries.inContainerMountStrategy("rclone", Map.of("mode", "fuse"))
                .toMountStrategy().patternType());
        assertEquals("docker_volume",
            Entries.dockerVolumeMountStrategy("local", Map.of("type", "tmpfs"))
                .toMountStrategy().type());
        assertEquals("local_bind", Entries.localBindMountStrategy().toMountStrategy().type());
    }
}
