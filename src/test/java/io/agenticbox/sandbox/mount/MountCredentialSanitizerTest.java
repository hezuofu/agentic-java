package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxMountConfigError;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MountCredentialSanitizerTest {

    private static Map<String, Object> s3MountEntry() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "mount");
        entry.put("mountStrategy", Map.of("type", "docker_volume"));
        entry.put("accessKeyId", "AKIAEXAMPLE");
        entry.put("secretAccessKey", "secret-value");
        entry.put("sessionToken", "token-value");
        return entry;
    }

    @Test
    void strategyNestedCredentialFieldsAreStripped() {
        Map<String, Object> pattern = new LinkedHashMap<>();
        pattern.put("type", "rclone");
        pattern.put("configFilePath", "/workspace/creds/rclone.conf");
        pattern.put("args", List.of("--transfers", "4"));
        Map<String, Object> strategy = new LinkedHashMap<>();
        strategy.put("type", "in_container");
        strategy.put("driverOptions", Map.of("secret", "value"));
        strategy.put("pattern", pattern);
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "mount");
        entry.put("mountStrategy", strategy);

        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", entry);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("entries", entries);

        MountCredentialSanitizer.SanitizeResult result = MountCredentialSanitizer.sanitizeRecord(record);

        assertEquals(List.of("data"), result.credentialPaths());
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitized = (Map<String, Object>) result.record().get("entries");
        @SuppressWarnings("unchecked")
        Map<String, Object> mount = (Map<String, Object>) sanitized.get("data");
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitizedStrategy = (Map<String, Object>) mount.get("mountStrategy");
        assertFalse(sanitizedStrategy.containsKey("driverOptions"), "driverOptions may carry secrets");
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitizedPattern = (Map<String, Object>) sanitizedStrategy.get("pattern");
        assertFalse(sanitizedPattern.containsKey("configFilePath"));
        assertFalse(sanitizedPattern.containsKey("args"));
        assertEquals("rclone", sanitizedPattern.get("type"), "pattern type is topology, keep it");
    }

    @Test
    void credentialFreeRcloneCacheArgumentsSurviveRedaction() {
        Map<String, Object> pattern = new LinkedHashMap<>();
        pattern.put("type", "rclone");
        pattern.put("args", List.of("--vfs-cache-mode", "writes"));
        Map<String, Object> strategy = new LinkedHashMap<>();
        strategy.put("type", "in_container");
        strategy.put("pattern", pattern);
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "mount");
        entry.put("mountStrategy", strategy);

        assertEquals(List.of(), MountCredentialFields.configuredFields(entry));

        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", entry);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("entries", entries);
        MountCredentialSanitizer.SanitizeResult result = MountCredentialSanitizer.sanitizeRecord(record);

        assertEquals(List.of(), result.credentialPaths());
    }

    @Test
    void nonCredentialRcloneArgumentsAreRedacted() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "mount");
        entry.put("mountStrategy", Map.of(
            "type", "in_container",
            "pattern", Map.of("type", "rclone", "args", List.of("--s3-secret-key", "abc"))
        ));

        assertTrue(MountCredentialFields.configuredFields(entry).contains("mountStrategy.pattern.args"));
    }

    @Test
    void credentialFilePointingAtManifestEntryIsRejected() {
        Map<String, Object> saFile = new LinkedHashMap<>();
        saFile.put("type", "file");
        saFile.put("content", "{\"type\":\"service_account\"}");
        Map<String, Object> credentialsDir = new LinkedHashMap<>();
        credentialsDir.put("type", "dir");
        credentialsDir.put("children", Map.of("sa.json", saFile));
        Map<String, Object> mountEntry = new LinkedHashMap<>();
        mountEntry.put("type", "gcs_mount");
        mountEntry.put("mountStrategy", Map.of("type", "docker_volume"));
        mountEntry.put("serviceAccountFile", "/workspace/credentials/sa.json");

        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("credentials", credentialsDir);
        entries.put("bucket", mountEntry);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("root", "/workspace");
        record.put("entries", entries);

        SandboxMountConfigError error = assertThrows(
            SandboxMountConfigError.class,
            () -> MountCredentialSanitizer.sanitizeRecord(record)
        );
        assertTrue(error.getMessage().contains("credential files cannot come from a serialized manifest entry"));
    }

    @Test
    void credentialFileOutsideManifestEntriesIsAllowed() {
        Map<String, Object> mountEntry = new LinkedHashMap<>();
        mountEntry.put("type", "gcs_mount");
        mountEntry.put("mountStrategy", Map.of("type", "docker_volume"));
        mountEntry.put("serviceAccountFile", "/etc/gcp/sa.json");
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("sa.json", mountEntry);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("root", "/workspace");
        record.put("entries", entries);

        MountCredentialSanitizer.SanitizeResult result = MountCredentialSanitizer.sanitizeRecord(record);

        assertEquals(List.of("sa.json"), result.credentialPaths());
    }

    @Test
    void credentialFileEnvironmentPointingAtRelativeEntryIsRejected() {
        Map<String, Object> awsEnv = new LinkedHashMap<>();
        awsEnv.put("type", "file");
        awsEnv.put("content", "aws-creds");
        Map<String, Object> credentialsDir = new LinkedHashMap<>();
        credentialsDir.put("type", "dir");
        credentialsDir.put("children", Map.of("aws.env", awsEnv));
        Map<String, Object> mountEntry = new LinkedHashMap<>();
        mountEntry.put("type", "s3_mount");
        mountEntry.put("mountStrategy", Map.of("type", "in_container"));
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("credentials", credentialsDir);
        entries.put("bucket", mountEntry);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("root", "/workspace");
        record.put("entries", entries);
        record.put("environment", Map.of(
            "AWS_SHARED_CREDENTIALS_FILE", Map.of("value", "credentials/aws.env")
        ));

        SandboxMountConfigError error = assertThrows(
            SandboxMountConfigError.class,
            () -> MountCredentialSanitizer.sanitizeRecord(record)
        );
        assertTrue(error.getMessage().contains("environment.AWS_SHARED_CREDENTIALS_FILE"));
    }

    @Test
    void credentialFileEnvironmentNamesMatchTsRules() {
        assertTrue(MountCredentialSanitizer.isMountCredentialFileEnvironmentName("AWS_SHARED_CREDENTIALS_FILE"));
        assertTrue(MountCredentialSanitizer.isMountCredentialFileEnvironmentName("GOOGLE_APPLICATION_CREDENTIALS"));
        assertTrue(MountCredentialSanitizer.isMountCredentialFileEnvironmentName("RCLONE_CONFIG"));
        assertTrue(MountCredentialSanitizer.isMountCredentialFileEnvironmentName("RCLONE_CONFIG_S3_FILE"));
        assertTrue(MountCredentialSanitizer.isMountCredentialFileEnvironmentName("RCLONE_CONFIG_GCS_PATH"));
        assertFalse(MountCredentialSanitizer.isMountCredentialFileEnvironmentName("RCLONE_CONFIG_S3"));
        assertFalse(MountCredentialSanitizer.isMountCredentialFileEnvironmentName("AWS_ACCESS_KEY_ID"));
        assertFalse(MountCredentialSanitizer.isMountCredentialFileEnvironmentName(null));
    }

    @Test
    void sanitizeStripsDirectCredentialFieldsAndReportsPaths() {
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", s3MountEntry());
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("root", "/workspace");
        record.put("entries", entries);

        MountCredentialSanitizer.SanitizeResult result = MountCredentialSanitizer.sanitizeRecord(record);

        assertEquals(List.of("data"), result.credentialPaths());
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitized = (Map<String, Object>) result.record().get("entries");
        @SuppressWarnings("unchecked")
        Map<String, Object> mount = (Map<String, Object>) sanitized.get("data");
        assertFalse(mount.containsKey("accessKeyId"));
        assertFalse(mount.containsKey("secretAccessKey"));
        assertFalse(mount.containsKey("sessionToken"));
        assertTrue(mount.containsKey("mountStrategy"), "topology must survive redaction");
    }

    @Test
    void sanitizeDoesNotTouchNonMountEntries() {
        Map<String, Object> fileEntry = new LinkedHashMap<>();
        fileEntry.put("type", "file");
        fileEntry.put("content", "hello");
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("notes.txt", fileEntry);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("entries", entries);

        MountCredentialSanitizer.SanitizeResult result = MountCredentialSanitizer.sanitizeRecord(record);

        assertEquals(List.of(), result.credentialPaths());
        @SuppressWarnings("unchecked")
        Map<String, Object> sanitized = (Map<String, Object>) result.record().get("entries");
        @SuppressWarnings("unchecked")
        Map<String, Object> file = (Map<String, Object>) sanitized.get("notes.txt");
        assertEquals("hello", file.get("content"));
    }

    @Test
    void sanitizeRecursesIntoDirectoryChildren() {
        Map<String, Object> children = new LinkedHashMap<>();
        children.put("bucket", s3MountEntry());
        Map<String, Object> dir = new LinkedHashMap<>();
        dir.put("type", "dir");
        dir.put("children", children);
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", dir);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("entries", entries);

        MountCredentialSanitizer.SanitizeResult result = MountCredentialSanitizer.sanitizeRecord(record);

        assertEquals(List.of("data/bucket"), result.credentialPaths());
    }

    @Test
    void exposurePolicyKeysAreRejected() {
        Map<String, Object> record = new HashMap<>();
        record.put("inContainerMountCredentialExposureAllowedPaths", List.of("data"));

        SandboxMountConfigError error = assertThrows(
            SandboxMountConfigError.class,
            () -> MountCredentialSanitizer.sanitizeRecord(record)
        );
        assertTrue(error.getMessage().contains("exposure policy"));
    }

    @Test
    void malformedEntriesAreRejected() {
        Map<String, Object> record = new HashMap<>();
        record.put("entries", List.of("not-an-object"));
        assertThrows(SandboxMountConfigError.class, () -> MountCredentialSanitizer.sanitizeRecord(record));

        Map<String, Object> nestedBad = new LinkedHashMap<>();
        nestedBad.put("type", "dir");
        nestedBad.put("children", List.of());
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", nestedBad);
        Map<String, Object> nestedRecord = new LinkedHashMap<>();
        nestedRecord.put("entries", entries);
        assertThrows(
            SandboxMountConfigError.class,
            () -> MountCredentialSanitizer.sanitizeRecord(nestedRecord)
        );
    }

    @Test
    void redactionPathsMustReferenceMounts() {
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", s3MountEntry());
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("entries", entries);

        MountCredentialSanitizer.validateRedactionPaths(record, List.of("data"));

        SandboxMountConfigError error = assertThrows(
            SandboxMountConfigError.class,
            () -> MountCredentialSanitizer.validateRedactionPaths(record, List.of("missing"))
        );
        assertTrue(error.getMessage().contains("does not refer to a mount entry"));
    }

    @Test
    void credentialMarkerMustBeArrayOfStrings() {
        assertThrows(
            SandboxMountConfigError.class,
            () -> MountCredentialSanitizer.readCredentialPaths(
                Map.of(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS, "data")
            )
        );
        assertThrows(
            SandboxMountConfigError.class,
            () -> MountCredentialSanitizer.readCredentialPaths(
                Map.of(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS, List.of(1, 2))
            )
        );
        assertEquals(
            List.of("data", "other"),
            MountCredentialSanitizer.readCredentialPaths(
                Map.of(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS, List.of("data", "other"))
            )
        );
    }

    @Test
    void serializeMetadataUnionsExistingAndDetectedPaths() {
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", s3MountEntry());
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("entries", entries);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("manifest", manifest);
        state.put(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS, List.of("legacy"));

        Map<String, Object> metadata = MountCredentialSanitizer.serializeRedactionMetadata(state);

        assertEquals(
            List.of("legacy", "data"),
            metadata.get(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS)
        );
        assertFalse(metadata.containsKey(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY));
    }

    @Test
    void deserializeMetadataKeepsOnlyKnownMarkers() {
        Map<String, Object> metadata = MountCredentialSanitizer.deserializeRedactionMetadata(Map.of(
            "manifest", Map.of(),
            "providerState", Map.of("environment", Map.of("AWS_SECRET_ACCESS_KEY", "x"))
        ));

        assertTrue(metadata.isEmpty());
    }
}
