package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors {@code sanitizeSerializedSandboxState} in runtime/sessionState.ts. */
class SerializedSandboxStateSanitizeTest {

    private static Map<String, Object> credentialMountEntry() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("type", "mount");
        entry.put("mountStrategy", Map.of("type", "in_container"));
        entry.put("accessKeyId", "AKIAEXAMPLE");
        entry.put("secretAccessKey", "secret-value");
        return entry;
    }

    private static Map<String, Object> manifestRecord(Map<String, Object> entry) {
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("data", entry);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("version", 1);
        record.put("root", "/workspace");
        record.put("entries", entries);
        return record;
    }

    private static SerializedSandboxState state(Map<String, Object> manifest, Map<String, Object> providerState) {
        SandboxSessionStateEnvelope envelope =
            SandboxSessionStateEnvelope.of("unix-local", manifest, providerState);
        return new SerializedSandboxState("unix-local", "root", "", envelope, Map.of());
    }

    @Test
    void credentialsAreStrippedAndTheRedactionMarkerIsStamped() {
        SerializedSandboxState sanitized = state(manifestRecord(credentialMountEntry()), Map.of()).sanitize();

        @SuppressWarnings("unchecked")
        Map<String, Object> entries = (Map<String, Object>) sanitized.sessionState().manifest().get("entries");
        @SuppressWarnings("unchecked")
        Map<String, Object> mount = (Map<String, Object>) entries.get("data");
        assertFalse(mount.containsKey("accessKeyId"), "accessKeyId must not be persisted");
        assertFalse(mount.containsKey("secretAccessKey"), "secretAccessKey must not be persisted");
        assertEquals(List.of("data"),
            sanitized.sessionState().providerState().get(
                io.agenticbox.sandbox.mount.MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS));
    }

    @Test
    void typedS3MountEnvironmentCredentialsAreBlankedAndEphemeral() {
        Map<String, Object> typedMount = new LinkedHashMap<>();
        typedMount.put("type", "s3_mount");
        typedMount.put("bucket", "bucket");
        typedMount.put("mountStrategy", Map.of("type", "in_container"));

        Map<String, Object> providerState = new LinkedHashMap<>();
        providerState.put("environment", Map.of("AWS_ACCESS_KEY_ID", "secret-in-provider"));
        Map<String, Object> manifest = manifestRecord(typedMount);
        Map<String, Object> environment = new LinkedHashMap<>();
        environment.put("AWS_ACCESS_KEY_ID",
            Map.of("value", "secret-in-manifest", "ephemeral", false, "description", "aws key"));
        manifest.put("environment", environment);

        SerializedSandboxState sanitized = state(manifest, providerState).sanitize();

        assertTrue(((Map<?, ?>) sanitized.sessionState().providerState().get("environment")).isEmpty(),
            "provider environment credentials must be dropped");
        @SuppressWarnings("unchecked")
        Map<String, Object> persistedEnvironment =
            (Map<String, Object>) sanitized.sessionState().manifest().get("environment");
        @SuppressWarnings("unchecked")
        Map<String, Object> value = (Map<String, Object>) persistedEnvironment.get("AWS_ACCESS_KEY_ID");
        assertEquals("", value.get("value"));
        assertEquals(true, value.get("ephemeral"));
        assertEquals("aws key", value.get("description"));
    }

    @Test
    void genericMountEnvironmentIsKeptBecauseTheReferenceOnlyNamesTypedMounts() {
        Map<String, Object> providerState = new LinkedHashMap<>();
        providerState.put("environment", Map.of("AWS_ACCESS_KEY_ID", "value"));

        SerializedSandboxState sanitized =
            state(manifestRecord(credentialMountEntry()), providerState).sanitize();

        assertEquals(Map.of("AWS_ACCESS_KEY_ID", "value"),
            sanitized.sessionState().providerState().get("environment"));
    }

    @Test
    void nonResumableAuthorityIsFlaggedAndEveryAgentEntryIsSanitized() {
        Map<String, Object> strategy = new LinkedHashMap<>();
        strategy.put("type", "in_container");
        strategy.put("driverOptions", Map.of("secret", "value"));
        Map<String, Object> entry = credentialMountEntry();
        entry.put("mountStrategy", strategy);

        SerializedSandboxState base = state(manifestRecord(entry), Map.of());
        SerializedSandboxState withAgent = new SerializedSandboxState(
            base.backendId(), base.currentAgentKey(), base.currentAgentName(), base.sessionState(),
            Map.of("child", new SerializedSessionEntry("unix-local", "child", "child",
                SandboxSessionStateEnvelope.of("unix-local", manifestRecord(credentialMountEntry()), Map.of()),
                false, false, false)));

        SerializedSandboxState sanitized = withAgent.sanitize();

        assertEquals(true,
            sanitized.sessionState().providerState().get(
                io.agenticbox.sandbox.mount.MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY));
        SerializedSessionEntry child = sanitized.sessionsByAgent().get("child");
        assertTrue(child.sessionState().providerState()
            .containsKey(io.agenticbox.sandbox.mount.MountCredentialSanitizer
                .KEY_REDACTED_MOUNT_CREDENTIAL_PATHS));
    }
}
