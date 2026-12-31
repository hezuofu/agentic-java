package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.manifest.EnvValueReference;
import io.agenticbox.sandbox.manifest.EnvValueReferences;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.mount.InContainerMounts;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateVersions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Guards for persisted session state before it is handed to a client. Mirrors the entry helpers of
 * {@code runtime/sessionState.ts}: {@code assertSessionStateEnvelope},
 * {@code serializedSessionEntryHasInContainerMounts} and
 * {@code serializedSessionEntryRequiresFreshMountAuthority}.
 *
 * <p>The envelope checks exist so a state written by another backend, an unsupported version, or a
 * different environment-preparation mode fails loudly instead of being resumed into a session whose
 * environment would not match what the manifest promised.
 */
public final class SandboxSessionStateAssertions {

    private SandboxSessionStateAssertions() {}

    /** Throws {@link UserError} when the envelope cannot be resumed by {@code client}. */
    public static void assertEnvelope(SandboxClient client, SandboxSessionStateEnvelope envelope) {
        if (envelope == null) {
            throw new UserError("RunState sandbox session state is missing.", null);
        }
        if (!SandboxSessionStateVersions.isSupported(envelope.version())) {
            throw new UserError(
                "Sandbox session state version " + envelope.version()
                    + " is not supported. Please use version "
                    + SandboxSessionStateVersions.CURRENT + ".",
                null
            );
        }
        if (!envelope.backendId().equals(client.backendId())) {
            throw new UserError(
                "RunState sandbox session backend does not match the configured sandbox client.", null);
        }
        // The JVM envelope models the mode as a boolean, so an unknown mode is unrepresentable; the
        // only mismatch left to catch is client-owned state on a runtime-owned client and vice versa.
        boolean clientPreparesEnvironment = client.preparesEnvironment();
        if (clientPreparesEnvironment != envelope.environmentPreparationClient()) {
            throw new UserError(
                "RunState sandbox session environment preparation does not match the configured "
                    + "sandbox client.",
                null
            );
        }
        if (envelope.environmentPreparationClient()
            && envelope.version() != SandboxSessionStateVersions.CURRENT) {
            throw new UserError(
                "Client-owned environment preparation requires the current sandbox session state "
                    + "version.",
                null
            );
        }
    }

    /** True when the persisted manifest still declares an in-container mount. */
    public static boolean entryHasInContainerMounts(SerializedSessionEntry entry) {
        if (entry == null) {
            return false;
        }
        return InContainerMounts.manifestHasInContainerMounts(entry.sessionState().manifest());
    }

    /**
     * Refuses persisted environment value references that the current trusted manifest cannot
     * resolve. Mirrors {@code assertTrustedEnvironmentForPersistedReferences}: a reference is lookup
     * metadata, so resuming without a trusted manifest, or with one that no longer declares the same
     * reference, would restore a variable nobody can fill in.
     *
     * @param requireMatchingReferences false when the client prepares the environment itself, where
     *     the reference is expected to be resolved by the client rather than by this manifest
     */
    public static void assertTrustedEnvironmentForPersistedReferences(
        SandboxSessionStateEnvelope envelope, Manifest trustedManifest, boolean requireMatchingReferences
    ) {
        Map<String, Object> persistedEnvironment = environmentRecord(envelope.manifest());
        if (persistedEnvironment.isEmpty()) {
            return;
        }
        List<String> referenceKeys = new ArrayList<>();
        for (Map.Entry<String, Object> entry : persistedEnvironment.entrySet()) {
            if (EnvValueReferences.isSerializedReference(entry.getValue())) {
                referenceKeys.add(entry.getKey());
            }
        }
        if (referenceKeys.isEmpty()) {
            return;
        }
        if (trustedManifest == null) {
            throw new UserError(
                "RunState sandbox session state with environment value references requires a current "
                    + "trusted manifest for the sandbox agent.",
                null
            );
        }
        if (!requireMatchingReferences) {
            return;
        }
        List<String> missing = new ArrayList<>();
        for (String key : referenceKeys) {
            Environment trusted = trustedManifest.environment().get(key);
            if (!(trusted instanceof EnvValueReference)) {
                missing.add(key);
            }
        }
        if (!missing.isEmpty()) {
            throw new UserError(
                "RunState sandbox session state contains environment value references that are not "
                    + "present in the current trusted manifest: " + String.join(", ", missing) + ".",
                null
            );
        }
    }

    private static Map<String, Object> environmentRecord(Map<String, Object> manifestRecord) {
        Object environment = manifestRecord == null ? null : manifestRecord.get("environment");
        if (!(environment instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    /**
     * True when the entry must not be resumed but recreated: it either keeps in-container mounts,
     * whose helper ran inside the old sandbox, or carries the non-restorable mount authority marker.
     */
    public static boolean entryRequiresFreshMountAuthority(SerializedSessionEntry entry) {
        if (entry == null) {
            return false;
        }
        return entryHasInContainerMounts(entry)
            || Boolean.TRUE.equals(entry.sessionState().providerState()
                .get(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY));
    }
}
