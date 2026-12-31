package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxClientOptions;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Ports the environment-credential pair rules of {@code validateMountCredentialEnvironmentPairs}. */
class MountEnvironmentCredentialPairTest {

    private static S3MountEntry s3InContainer(String accessKeyId, String secretAccessKey) {
        return new S3MountEntry(
                EntryCommon.empty(),
                "s3://bucket/prefix",
                "/workspace/data",
                false,
                new MountStrategy("in_container", Map.of()),
                "bucket",
                "prefix",
                "us-east-1",
                null,
                null,
                accessKeyId,
                secretAccessKey,
                null);
    }

    private static Manifest manifestWith(S3MountEntry entry) {
        return Manifest.builder().putEntry("data", entry).build();
    }

    private static Map<String, Object> env(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            result.put(String.valueOf(pairs[index]), pairs[index + 1]);
        }
        return result;
    }

    @Test
    void rejectsAHalfConfiguredS3EnvironmentPair() {
        Manifest manifest = manifestWith(s3InContainer(null, null));

        SandboxMountError error = assertThrows(SandboxMountError.class, () ->
                MountSecurity.validateMountEnvironmentCredentialBoundaries(
                        manifest, env("AWS_ACCESS_KEY_ID", "AKIA")));

        assertTrue(error.getMessage().contains("AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY"));
        assertEquals("s3_mount", error.details().get("mountType"));
    }

    @Test
    void acceptsACompleteS3EnvironmentPair() {
        Manifest manifest = manifestWith(s3InContainer(null, null));

        assertDoesNotThrow(() -> MountSecurity.validateMountEnvironmentCredentialBoundaries(
                manifest, env("AWS_ACCESS_KEY_ID", "AKIA", "AWS_SECRET_ACCESS_KEY", "SECRET")));
    }

    @Test
    void requiresThePairWhenASessionTokenIsPresent() {
        Manifest manifest = manifestWith(s3InContainer(null, null));

        SandboxMountError error = assertThrows(SandboxMountError.class, () ->
                MountSecurity.validateMountEnvironmentCredentialBoundaries(
                        manifest, env("AWS_SESSION_TOKEN", "TOKEN")));

        assertTrue(error.getMessage().contains("when a session token is provided"));
    }

    @Test
    void deferredManifestValuesCountAsPresentOnlyWhenTheClientPreparesTheEnvironment() {
        Manifest manifest = manifestWith(s3InContainer(null, null))
                .toBuilder()
                .putEnvironment("AWS_SECRET_ACCESS_KEY", Environment.resolved(() -> "SECRET"))
                .build();
        Map<String, Object> resolvedByCaller = env("AWS_ACCESS_KEY_ID", "AKIA");

        assertThrows(SandboxMountError.class, () ->
                MountSecurity.validateMountEnvironmentCredentialBoundaries(
                        manifest, resolvedByCaller),
            "an unresolved secret reads as missing for a runtime-owned environment");
        assertDoesNotThrow(() -> MountSecurity.validateMountEnvironmentCredentialBoundaries(
                manifest, resolvedByCaller, true),
            "a client-owned environment may still be filling the secret in");
    }

    @Test
    void rejectsAHalfConfiguredRcloneRemoteBlock() {
        Manifest manifest = manifestWith(s3InContainer("AKIA", "SECRET"));

        SandboxMountError error = assertThrows(SandboxMountError.class, () ->
                MountSecurity.validateMountEnvironmentCredentialBoundaries(
                        manifest, env("RCLONE_CONFIG_S3_ACCESS_KEY_ID", "REMOTEKEY")));

        assertTrue(error.getMessage().contains("Rclone remote environment credentials"));
        assertEquals("RCLONE_CONFIG_S3", error.details().get("remote"));
    }

    @Test
    void effectiveEnvironmentKeepsDeferredPresenceWithoutContent() {
        Manifest manifest = Manifest.builder()
                .putEnvironment("AWS_SECRET_ACCESS_KEY", Environment.resolved(() -> "SECRET"))
                .putEnvironment("AWS_ACCESS_KEY_ID", Environment.of("AKIA"))
                .build();

        Set<String> unresolved = MountSecurity.unresolvedEnvironmentNames(manifest, Map.of());
        Map<String, String> effective =
                MountSecurity.mountEffectiveEnvironment(manifest, Map.of(), unresolved);

        assertEquals(Set.of("AWS_SECRET_ACCESS_KEY"), unresolved);
        assertEquals("AKIA", effective.get("AWS_ACCESS_KEY_ID"));
        assertEquals("__openai_unresolved_environment_reference__", effective.get("AWS_SECRET_ACCESS_KEY"));
    }

    @Test
    void clientEnvironmentPreparationChangesTheCreateValidationOutcome() {
        Manifest manifest = manifestWith(s3InContainer(null, null))
                .toBuilder()
                .putEnvironment("AWS_ACCESS_KEY_ID", Environment.of("AKIA"))
                .putEnvironment("AWS_SECRET_ACCESS_KEY", Environment.resolved(() -> "SECRET"))
                .build();
        SandboxClientCreateArgs args = SandboxClientCreateArgs.of(manifest, SandboxClientOptions.empty());

        assertThrows(SandboxMountError.class, args::normalize,
            "the concrete access key next to a value the runtime has not resolved is a half pair");
        assertDoesNotThrow(() -> args.normalize(true),
            "a client-owned environment is allowed to fill the secret in later");
    }
}
