package io.agenticbox.sandbox.entries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Typed mount patterns, mirroring MountPattern and its four variants in entries/types.ts. */
class MountPatternTest {

    @Test
    void absentPatternParsesToNull() {
        assertNull(MountPattern.parse(null));
    }

    @Test
    void rcloneKeepsItsKnownFieldsAndTheRawMap() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("type", "rclone");
        raw.put("mode", "fuse");
        raw.put("remoteName", "bucket");
        raw.put("extraArgs", List.of("--vfs-cache-mode", "full"));
        raw.put("configFilePath", "/run/secrets/rclone.conf");
        raw.put("providerSpecificKey", 7);

        var pattern = assertInstanceOf(MountPattern.Rclone.class, MountPattern.parse(raw));

        assertEquals("rclone", pattern.type());
        assertEquals("fuse", pattern.mode());
        assertEquals("bucket", pattern.remoteName());
        assertEquals(List.of("--vfs-cache-mode", "full"), pattern.extraArgs());
        assertEquals("/run/secrets/rclone.conf", pattern.configFilePath());
        assertEquals(7, pattern.toJsonMap().get("providerSpecificKey"));
    }

    @Test
    void fuseAcceptsStringOrListCommandsAndNumbers() {
        var single = assertInstanceOf(MountPattern.Fuse.class, MountPattern.parse(Map.of(
                "type", "fuse", "command", "mount.bin", "cacheSizeMb", 128)));
        assertEquals(List.of("mount.bin"), single.command());
        assertEquals(128.0, single.cacheSizeMb());

        var listed = assertInstanceOf(MountPattern.Fuse.class, MountPattern.parse(Map.of(
                "type", "fuse", "command", List.of("a", "b"), "allowOther", true)));
        assertEquals(List.of("a", "b"), listed.command());
        assertTrue(listed.allowOther());
        assertNull(listed.cachePath());
    }

    @Test
    void mountpointReadsNestedOptions() {
        var pattern = assertInstanceOf(MountPattern.Mountpoint.class,
                MountPattern.parse(Map.of("type", "mountpoint",
                        "options", Map.of("prefix", "p", "region", "us-east-1"))));

        assertEquals("p", pattern.options().prefix());
        assertEquals("us-east-1", pattern.options().region());
        assertNull(pattern.options().endpointUrl());
    }

    @Test
    void mountpointWithoutOptionsReadsAsAllNull() {
        var pattern = assertInstanceOf(MountPattern.Mountpoint.class,
                MountPattern.parse(Map.of("type", "mountpoint")));

        assertNull(pattern.options().prefix());
        assertEquals(Map.of(), pattern.toJsonMap().entrySet().stream()
                .filter(entry -> !entry.getKey().equals("type"))
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
    }

    @Test
    void s3FilesKeepsNullExtraOptionValues() {
        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("allow-other", "true");
        extras.put("uid", null);
        var raw = new LinkedHashMap<String, Object>();
        raw.put("type", "s3files");
        raw.put("options", Map.of("mountTargetIp", "10.0.0.1", "extraOptions", extras));

        var pattern = assertInstanceOf(MountPattern.S3Files.class, MountPattern.parse(raw));

        assertEquals("10.0.0.1", pattern.options().mountTargetIp());
        assertEquals("true", pattern.options().extraOptions().get("allow-other"));
        assertTrue(pattern.options().extraOptions().containsKey("uid"));
        assertNull(pattern.options().extraOptions().get("uid"));
    }

    @Test
    void unknownPatternTypesArePreserved() {
        var pattern = assertInstanceOf(MountPattern.Unknown.class,
                MountPattern.parse(Map.of("type", "custom_provider", "flag", true)));

        assertEquals("custom_provider", pattern.type());
        assertEquals(true, pattern.toJsonMap().get("flag"));
    }

    @Test
    void malformedPatternsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> MountPattern.parse("rclone"));
        assertThrows(IllegalArgumentException.class, () -> MountPattern.parse(Map.of("mode", "fuse")));
        assertThrows(IllegalArgumentException.class, () -> MountPattern.parse(Map.of("type", " ")));
        assertThrows(IllegalArgumentException.class,
                () -> MountPattern.parse(Map.of(1, "type")));
    }

    @Test
    void namedProvidersAreListedButNotEnumerated() {
        assertTrue(MountProviders.isKnown("s3"));
        assertTrue(MountProviders.isKnown("s3_files"));
        assertTrue(!MountProviders.isKnown("custom"));
        assertTrue(!MountProviders.isKnown(null));
        assertEquals(6, MountProviders.known().size());
    }
}
