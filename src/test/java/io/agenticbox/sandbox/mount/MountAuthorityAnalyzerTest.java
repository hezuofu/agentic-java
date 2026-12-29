package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MountAuthorityAnalyzerTest {

    private static Map<String, Object> s3Mount(Map<String, Object> config) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "s3_mount");
        entry.put("mountStrategy", Map.of("type", "docker_volume"));
        if (config != null) {
            entry.put("config", config);
        }
        return entry;
    }

    @Test
    void typedMountWithOnlyTopologyConfigIsResumable() {
        Map<String, Object> entry = s3Mount(Map.of(
            "bucket", "b", "prefix", "p", "region", "us-east-1", "endpointUrl", "https://x"
        ));

        assertFalse(MountAuthorityAnalyzer.mountHasNonResumableAuthority(entry));
        assertFalse(MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(entry));
    }

    @Test
    void unknownConfigKeyMakesTypedMountNonResumable() {
        Map<String, Object> entry = s3Mount(Map.of("bucket", "b", "customSecret", "leaked"));

        assertTrue(MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(entry));
        assertTrue(MountAuthorityAnalyzer.mountHasNonResumableAuthority(entry));
    }

    @Test
    void plainMountConfigIsAlwaysOpaque() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "mount");
        entry.put("mountStrategy", Map.of("type", "docker_volume"));
        entry.put("config", Map.of("anything", "value"));

        assertTrue(MountAuthorityAnalyzer.mountHasNonResumableAuthority(entry));
    }

    @Test
    void boxMountPathIsTopologyNotOpacity() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "box_mount");
        entry.put("mountStrategy", Map.of("type", "docker_volume"));
        entry.put("config", Map.of("path", "/folder", "ownedBy", "user"));

        assertFalse(MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(entry));
    }

    @Test
    void driverOptionsMakeAuthorityNonResumable() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "s3_mount");
        entry.put("mountStrategy", Map.of("type", "docker_volume", "driverOptions", Map.of("opt", "1")));

        assertTrue(MountAuthorityAnalyzer.mountHasNonResumableAuthority(entry));
    }

    @Test
    void emptyDriverOptionsAreResumable() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "s3_mount");
        entry.put("mountStrategy", Map.of("type", "docker_volume", "driverOptions", Map.of()));

        assertFalse(MountAuthorityAnalyzer.mountHasNonResumableAuthority(entry));
    }

    @Test
    void patternArgumentsAndCommandMakeAuthorityNonResumable() {
        Map<String, Object> withArgs = new LinkedHashMap<>();
        withArgs.put("type", "mount");
        withArgs.put("mountStrategy", Map.of(
            "type", "in_container",
            "pattern", Map.of("type", "rclone", "args", List.of("--vfs-cache-mode", "writes"))
        ));

        Map<String, Object> withCommand = new LinkedHashMap<>();
        withCommand.put("type", "mount");
        withCommand.put("mountStrategy", Map.of(
            "type", "in_container",
            "pattern", Map.of("type", "rclone", "command", "rclone mount")
        ));

        assertTrue(MountAuthorityAnalyzer.mountHasNonResumableAuthority(withArgs),
            "TS treats any non-empty args as opaque authority at mount level");
        assertTrue(MountAuthorityAnalyzer.mountHasNonResumableAuthority(withCommand));
    }

    @Test
    void s3FilesExtraOptionsMakeAuthorityNonResumable() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "s3_files_mount");
        entry.put("mountStrategy", Map.of("type", "docker_volume"));
        entry.put("extraOptions", Map.of("nfsOptions", "-o rw"));

        assertTrue(MountAuthorityAnalyzer.mountHasNonResumableAuthority(entry));
    }

    @Test
    void recordAnalysisWalksDirectoryChildren() {
        Map<String, Object> opaque = s3Mount(Map.of("bucket", "b", "extra", "x"));
        Map<String, Object> dir = new LinkedHashMap<>();
        dir.put("type", "dir");
        dir.put("children", Map.of("bucket", opaque));
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("entries", Map.of("data", dir));

        assertTrue(MountAuthorityAnalyzer.recordHasNonResumableAuthority(record));
        assertFalse(MountAuthorityAnalyzer.recordHasNonResumableAuthority(Map.of("entries", Map.of())));
    }

    @Test
    void inContainerMountsDetectedAndRejectedForDocker() {
        Map<String, Object> inContainer = new LinkedHashMap<>();
        inContainer.put("type", "mount");
        inContainer.put("mountStrategy", Map.of("type", "in_container"));
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("entries", Map.of("data", inContainer));

        assertTrue(InContainerMounts.manifestHasInContainerMounts(record));
        assertThrows(
            io.agenticbox.sandbox.error.SandboxMountConfigError.class,
            () -> InContainerMounts.assertNoInContainerMounts(record)
        );

        Map<String, Object> volumeMount = new LinkedHashMap<>();
        volumeMount.put("type", "mount");
        volumeMount.put("mountStrategy", Map.of("type", "docker_volume"));
        Map<String, Object> safeRecord = new LinkedHashMap<>();
        safeRecord.put("entries", Map.of("data", volumeMount));
        assertFalse(InContainerMounts.manifestHasInContainerMounts(safeRecord));
    }

    @Test
    void serializeMetadataRecordsAutoDetectedNonResumableAuthority() {
        Map<String, Object> entry = s3Mount(Map.of("bucket", "b", "customSecret", "leaked"));
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("manifest", Map.of("entries", Map.of("data", entry)));

        Map<String, Object> metadata = MountCredentialSanitizer.serializeRedactionMetadata(state);

        assertTrue(Boolean.TRUE.equals(
            metadata.get(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY)
        ), "opaque config must set the non-resumable marker without prior input");
    }
}
