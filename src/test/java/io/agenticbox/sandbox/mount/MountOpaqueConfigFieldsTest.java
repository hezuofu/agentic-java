package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors {@code mountConfigContainsOpaqueFields} in the credential-field reader. */
class MountOpaqueConfigFieldsTest {

    private static Map<String, Object> entry(String type, Map<String, Object> config, Object... extra) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", type);
        entry.put("config", config);
        for (int index = 0; index + 1 < extra.length; index += 2) {
            entry.put(String.valueOf(extra[index]), extra[index + 1]);
        }
        return entry;
    }

    @Test
    void typedMountTopologyConfigIsNotACredentialField() {
        Map<String, Object> entry = entry("s3_mount",
            Map.of("bucket", "b", "prefix", "p", "region", "r"), "mountStrategy", Map.of("type", "in_container"));

        assertFalse(MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(entry));
        assertFalse(MountCredentialFields.configuredFields(entry).contains("config"));
    }

    @Test
    void typedMountConfigOutsideTopologyCountsAsCredentials() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("bucket", "b");
        config.put("sessionToken", "secret");
        Map<String, Object> entry = entry("s3_mount", config, "mountStrategy", Map.of("type", "in_container"));

        assertTrue(MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(entry));
        assertEquals(List.of("config"), MountCredentialFields.configuredFields(entry));
    }

    @Test
    void plainMountConfigIsAlwaysOpaque() {
        Map<String, Object> entry = entry("mount", Map.of("anything", 1), "mountStrategy",
            Map.of("type", "in_container"));

        assertTrue(MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(entry));
        assertEquals(List.of("config"), MountCredentialFields.configuredFields(entry));
        assertTrue(MountCredentialSanitizer.configuredDirectCredentialFields(entry).contains("config"));
    }

    @Test
    void unknownTypedMountTypeAndEmptyConfigAreHandled() {
        assertTrue(MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(
            entry("mystery_mount", Map.of("x", 1))));
        assertFalse(MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(
            entry("mystery_mount", Map.of())));
        assertEquals(List.of(), MountCredentialFields.configuredFields(entry("s3_mount", Map.of())));
    }
}
