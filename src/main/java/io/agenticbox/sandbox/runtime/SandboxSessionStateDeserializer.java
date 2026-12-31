package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.mount.PathGrantRebind;
import io.agenticbox.sandbox.session.SandboxSessionState;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.shared.SandboxEnvironment;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Turns one persisted session entry back into a live session state. Mirrors
 * {@code deserializeSandboxSessionStateEntry} in {@code runtime/sessionState.ts}.
 *
 * <p>The guard order is part of the contract: backend match, trusted-manifest resolution, envelope
 * identity, environment references, in-container mount refusal, mount-credential rebind, client
 * validation, provider deserialization, environment materialisation, credential/path-grant rebind,
 * then the final boundary validations. A guard that ran late would let a partially rebuilt manifest
 * reach a backend.</p>
 *
 * <p><b>Deliberate differences</b> (the JVM has no equivalent to mutate):</p>
 * <ul>
 *   <li>The client hook is passed in as {@link StateDeserializer} instead of being an optional method
 *       on {@link SandboxClient}, because the JVM client returns a typed state rather than a map.</li>
 *   <li>{@code state.sessionIdentity} is a Docker-specific mutable field in the reference. The JVM
 *       state has no such field, so the Docker branch only drops the persisted key from the provider
 *       state map handed to the client.</li>
 * </ul>
 */
public final class SandboxSessionStateDeserializer {

    /** Rebuilds a provider state map into a live session state (the reference's client hook). */
    @FunctionalInterface
    public interface StateDeserializer {
        SandboxSessionState deserialize(Map<String, Object> providerState);
    }

    private SandboxSessionStateDeserializer() {}

    /**
     * The generic deserializer for a backend whose own state lives entirely in the provider map: it
     * reads back the map this class just wrote. A backend that keeps richer state passes its own hook
     * instead.
     */
    public static StateDeserializer fromProviderManifest() {
        return providerState -> {
            Object manifestRecord = providerState.get("manifest");
            Manifest manifest = manifestRecord instanceof Map<?, ?> raw
                    ? ManifestRecords.deserialize(stringObjectMap(raw))
                    : null;
            return new SandboxSessionState.Plain(
                    manifest,
                    null,
                    null,
                    null,
                    Boolean.TRUE.equals(providerState.get("workspaceReady")),
                    stringMap(providerState.get("environment")),
                    Map.of());
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> stringObjectMap(Map<?, ?> raw) {
        return (Map<String, Object>) raw;
    }

    /** Mirrors {@code assertTrustedManifestForDockerRunState}. */
    public static void assertTrustedManifestForDockerRunState(
            SandboxClient client, Manifest trustedManifest) {
        if ("docker".equals(client.backendId()) && trustedManifest == null) {
            throw new UserError(
                    "Docker RunState resume requires a current trusted manifest for the sandbox agent.",
                    null);
        }
    }

    /**
     * Restores {@code entry} into a live state, or empty when there is nothing persisted.
     *
     * @param trustedManifest manifest this runtime verified as current, or null
     * @param trustedManifestAlreadyResolved true when the caller already ran the trust check
     * @param deserializer the backend's own deserialization hook
     */
    public static Optional<SandboxSessionState> deserialize(
            SandboxClient client,
            SerializedSessionEntry entry,
            Manifest trustedManifest,
            boolean trustedManifestAlreadyResolved,
            StateDeserializer deserializer) {
        if (entry == null) {
            return Optional.empty();
        }
        if (!java.util.Objects.equals(entry.backendId(), client.backendId())) {
            throw new UserError(
                    "RunState sandbox backend does not match the configured sandbox client.", null);
        }
        Manifest resolvedTrusted = trustedManifestAlreadyResolved
                ? trustedManifest
                : ResumeManifestVerifier.resolveTrustedManifestForResume(client, trustedManifest);
        assertTrustedManifestForDockerRunState(client, resolvedTrusted);

        SandboxSessionStateEnvelope envelope = entry.sessionState();
        SandboxSessionStateAssertions.assertEnvelope(client, envelope);
        boolean clientPreparesEnvironment = client.preparesEnvironment();
        if (clientPreparesEnvironment && resolvedTrusted == null) {
            throw new UserError(
                    "Client-owned environment preparation requires a current trusted manifest before "
                            + "resuming sandbox session state.",
                    null);
        }
        SandboxSessionStateAssertions.assertTrustedEnvironmentForPersistedReferences(
                envelope, resolvedTrusted, !clientPreparesEnvironment);
        Manifest persistedManifest = ManifestRecords.deserialize(envelope.manifest());
        if (MountSecurity.manifestHasInContainerMounts(persistedManifest)) {
            throw new SandboxMountError(
                    "Sandbox session state with in-container mounts cannot be resumed safely. Create a "
                            + "fresh sandbox so mount helpers are recreated from current trusted "
                            + "configuration.",
                    null,
                    SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }

        Set<String> redactedPaths = new LinkedHashSet<>(
                MountCredentialSanitizer.readCredentialPaths(envelope.providerState()));
        Manifest prevalidatedManifest = LiveMountAuthority.rebindPersistedMountCredentials(
                persistedManifest, resolvedTrusted, redactedPaths);
        Map<String, Object> stateWaitingOnRebind = new LinkedHashMap<>(envelope.providerState());
        stateWaitingOnRebind.remove(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS);
        MountSecurity.assertMountCredentialsRebound(stateWaitingOnRebind, prevalidatedManifest);

        client.validateSessionStateForResume(envelope);

        Manifest materializedTrusted = resolvedTrusted == null
                ? null
                : clientPreparesEnvironment
                    ? resolvedTrusted
                    : MountSecurity.resolveAndValidateMountEnvironment(resolvedTrusted);

        SandboxSessionState state = deserializer.deserialize(
                providerStateWithSdkEnvelopeFields(envelope, prevalidatedManifest, materializedTrusted));
        if (state == null) {
            throw new IllegalStateException(
                    "The sandbox client declined to deserialize a state it was handed.");
        }

        Map<String, String> environment = new LinkedHashMap<>(
                state.environment() == null ? Map.of() : state.environment());
        if (!clientPreparesEnvironment && !"docker".equals(client.backendId())
                && materializedTrusted != null) {
            // Keep the provider's own values for keys the trusted manifest still supplies as
            // references, and take fresh values for everything else: a reference is runtime authority
            // and must not be replaced by a persisted copy, which may be stale or redacted.
            Map<String, String> resolvedTrustedEnvironment =
                    materializedTrusted.resolveEnvironment(Map.of());
            Map<String, String> merged = new LinkedHashMap<>(
                    client.resolveTrustedEnvironmentForResume(environment));
            merged.putAll(resolvedTrustedEnvironment);
            environment = merged;
        }

        boolean dockerWithoutClientPreparation =
                "docker".equals(client.backendId()) && !clientPreparesEnvironment;
        Manifest credentialReboundManifest = clientPreparesEnvironment
                ? prevalidatedManifest
                : LiveMountAuthority.rebindPersistedMountCredentials(
                        state.manifest(), materializedTrusted, redactedPaths);

        PathGrantRebind.Result grantsRebound = PathGrantRebind.rebind(
                credentialReboundManifest,
                materializedTrusted,
                dockerWithoutClientPreparation && materializedTrusted != null,
                false,
                new LinkedHashSet<>(stringList(
                        envelope.providerState().get(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY))));

        SandboxSessionState rebound = new SandboxSessionState.Plain(
                grantsRebound.manifest(),
                state.snapshot(),
                state.snapshotFingerprint(),
                state.snapshotFingerprintVersion(),
                state.workspaceReady(),
                environment,
                state.exposedPorts());

        MountSecurity.assertMountCredentialsRebound(
                providerStateForRebindCheck(envelope, rebound), rebound.manifest());
        MountSecurity.validateMountCredentialBoundaries(rebound.manifest());
        MountSecurity.validateMountEnvironmentCredentialBoundaries(
                clientPreparesEnvironment ? resolvedTrusted : rebound.manifest(),
                clientPreparesEnvironment ? Map.of() : new LinkedHashMap<>(rebound.environment()),
                clientPreparesEnvironment);
        PathGrantRebind.assertHostPathGrantsRebound(
                new LinkedHashSet<>(grantsRebound.unresolvedHostPathPaths()));
        return Optional.of(rebound);
    }

    /**
     * The provider state handed to the client, with the SDK envelope fields merged back in — the
     * reference's {@code providerStateWithSdkEnvelopeFields}. The manifest is always the rebound
     * persisted topology, while its {@code environment} comes from the trusted manifest so a guest
     * never resolves a stale or redacted value.
     */
    public static Map<String, Object> providerStateWithSdkEnvelopeFields(
            SandboxSessionStateEnvelope envelope,
            Manifest persistedManifest,
            Manifest trustedManifest) {
        Map<String, Object> providerState = new LinkedHashMap<>(
                SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields(
                        envelope.backendId(), envelope.providerState()));
        Map<String, String> persistedEnvironment =
                (!clientPrepares(envelope) || trustedManifest == null)
                        && isStringRecord(providerState.get("environment"))
                        ? stringMap(providerState.get("environment"))
                        : null;
        providerState.remove("environment");
        if (persistedEnvironment != null) {
            providerState.put("environment", persistedEnvironment);
        }
        Map<String, Object> manifestRecord = new LinkedHashMap<>(
                ManifestRecords.serialize(persistedManifest).record());
        if (trustedManifest != null) {
            manifestRecord.put("environment",
                    SandboxEnvironment.serializeManifestEnvironment(trustedManifest));
        }
        providerState.put("manifest", manifestRecord);
        if (envelope.snapshot() != null) {
            providerState.put("snapshot", envelope.snapshot());
        }
        if (envelope.snapshotFingerprint() != null) {
            providerState.put("snapshotFingerprint", envelope.snapshotFingerprint());
        }
        if (envelope.snapshotFingerprintVersion() != null) {
            providerState.put("snapshotFingerprintVersion", envelope.snapshotFingerprintVersion());
        }
        providerState.put("workspaceReady", envelope.workspaceReady());
        if (!envelope.exposedPorts().isEmpty()) {
            providerState.put("exposedPorts", new LinkedHashMap<>(envelope.exposedPorts()));
        }
        return providerState;
    }

    private static boolean clientPrepares(SandboxSessionStateEnvelope envelope) {
        return envelope.environmentPreparationClient();
    }

    /** The marker map the rebind assertion reads, rebuilt from a state that is already rebound. */
    private static Map<String, Object> providerStateForRebindCheck(
            SandboxSessionStateEnvelope envelope, SandboxSessionState state) {
        Map<String, Object> providerState = new LinkedHashMap<>(
                SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields(
                        envelope.backendId(), envelope.providerState()));
        providerState.remove(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS);
        return providerState;
    }

    private static boolean isStringRecord(Object value) {
        return value instanceof Map<?, ?> map
                && map.values().stream().allMatch(item -> item instanceof String);
    }

    private static Map<String, String> stringMap(Object value) {
        Map<String, String> out = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, item) -> {
                if (key instanceof String name && item instanceof String text) {
                    out.put(name, text);
                }
            });
        }
        return out;
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().filter(item -> item instanceof String).map(String.class::cast).toList();
    }
}
