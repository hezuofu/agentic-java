package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.GCSMountEntry;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Credential file references and effective-path rejection, mirroring mountSecurity.ts. */
class MountCredentialFileReferencesTest {

    @Test
    void effectiveEnvironmentLetsExplicitValuesWin() {
        Manifest manifest = Manifest.builder()
            .root("/workspace")
            .environment(Map.of("AWS_ACCESS_KEY_ID", Environment.of("from-manifest"),
                "PLAIN", Environment.of("kept")))
            .build();

        Map<String, String> effective =
            MountSecurity.effectiveEnvironment(manifest, Map.of("AWS_ACCESS_KEY_ID", "from-arg"));

        assertEquals("from-arg", effective.get("AWS_ACCESS_KEY_ID"));
        assertEquals("kept", effective.get("PLAIN"));
    }

    @Test
    void referencesCollectDirectFieldsPatternAndEnvironmentNames() {
        GCSMountEntry entry = new GCSMountEntry(EntryCommon.empty(), "gs://bucket", "/data", false,
            new MountStrategy("in_container", Map.of("pattern", Map.of("configFilePath", "/cfg/fuse.conf"))),
            "bucket", null, null, null, null, null, null, "/creds/sa.json", null);
        Manifest manifest = Manifest.builder()
            .root("/workspace")
            .environment(Map.of("GOOGLE_APPLICATION_CREDENTIALS", Environment.of("/creds/aws"),
                "NOT_A_FILE", Environment.of("/creds/ignored")))
            .build();

        List<MountSecurity.MountCredentialFileReference> refs =
            MountSecurity.mountCredentialFileReferences(manifest, entry);

        List<String> fields = refs.stream().map(MountSecurity.MountCredentialFileReference::field).toList();
        assertTrue(fields.contains("serviceAccountFile"), fields.toString());
        assertTrue(fields.contains("mountStrategy.pattern.configFilePath"), fields.toString());
        assertTrue(fields.contains("environment.GOOGLE_APPLICATION_CREDENTIALS"), fields.toString());
        assertTrue(!fields.contains("environment.NOT_A_FILE"), fields.toString());
    }

    @Test
    void blankCredentialValuesAreIgnored() {
        GCSMountEntry entry = new GCSMountEntry(EntryCommon.empty(), "gs://bucket", "/data", false,
            null, "bucket", null, null, null, null, null, null, "   ", null);

        assertTrue(MountSecurity.mountCredentialFileReferences(
            Manifest.builder().root("/workspace").build(), entry).isEmpty());
    }

    @Test
    void credentialFilesUnderRecursiveEntriesAreRejected() {
        GCSMountEntry entry = new GCSMountEntry(EntryCommon.empty(), "gs://bucket", "/data", false,
            null, "bucket", null, null, null, null, null, null, "/workspace/creds/sa.json", null);
        List<MountSecurity.MountCredentialFileReference> refs =
            MountSecurity.mountCredentialFileReferences(
                Manifest.builder().root("/workspace").build(), entry);
        List<MountSecurity.EffectiveManifestEntryPath> entries = List.of(
            new MountSecurity.EffectiveManifestEntryPath("/workspace/creds", true));

        SandboxMountError error = assertThrows(SandboxMountError.class,
            () -> MountSecurity.validateMountCredentialFileEffectivePaths(entry, "/data", refs, entries));

        assertEquals("Mount credential files cannot resolve to a serialized manifest entry.",
            error.getMessage());
        assertEquals("mount_config_invalid", error.code().wireValue());
    }

    @Test
    void credentialFilesOutsideSerializedEntriesPass() {
        GCSMountEntry entry = new GCSMountEntry(EntryCommon.empty(), "gs://bucket", "/data", false,
            null, "bucket", null, null, null, null, null, null, "/creds/sa.json", null);
        List<MountSecurity.MountCredentialFileReference> refs =
            MountSecurity.mountCredentialFileReferences(
                Manifest.builder().root("/workspace").build(), entry);

        MountSecurity.validateMountCredentialFileEffectivePaths(entry, "/data", refs,
            List.of(new MountSecurity.EffectiveManifestEntryPath("/workspace/src", false)));
    }

    @Test
    void nonRecursiveEntriesMatchExactly() {
        GCSMountEntry entry = new GCSMountEntry(EntryCommon.empty(), "gs://bucket", "/data", false,
            null, "bucket", null, null, null, null, null, null, "/workspace/src/key.json", null);
        List<MountSecurity.MountCredentialFileReference> refs =
            MountSecurity.mountCredentialFileReferences(
                Manifest.builder().root("/workspace").build(), entry);

        MountSecurity.validateMountCredentialFileEffectivePaths(entry, "/data", refs,
            List.of(new MountSecurity.EffectiveManifestEntryPath("/workspace/src", false)));

        assertThrows(SandboxMountError.class,
            () -> MountSecurity.validateMountCredentialFileEffectivePaths(entry, "/data", refs,
                List.of(new MountSecurity.EffectiveManifestEntryPath("/workspace/src/key.json", false))));
    }

    @Test
    void recursiveSourcesAreRecognisedByType() {
        LocalDirEntry dir = new LocalDirEntry(EntryCommon.empty(), "/host/src");
        assertTrue(MountSecurity.isRecursiveSource(dir));
        assertTrue(MountSecurity.EffectiveManifestEntryPath.of(dir, "/workspace/src").recursive());
        assertTrue(!MountSecurity.isRecursiveSource(null));
    }

    @Test
    void referenceRecordRejectsBlankFieldsAndPaths() {
        assertEquals("Mount credential file reference needs a field.",
            assertThrows(IllegalArgumentException.class,
                () -> new MountSecurity.MountCredentialFileReference(" ", "/creds")).getMessage());
        assertThrows(IllegalArgumentException.class,
            () -> new MountSecurity.MountCredentialFileReference("serviceAccountFile", " "));
        assertEquals(Map.of("field", "serviceAccountFile", "path", "/creds"),
            new MountSecurity.MountCredentialFileReference("serviceAccountFile", "/creds").toJson());
    }
}
