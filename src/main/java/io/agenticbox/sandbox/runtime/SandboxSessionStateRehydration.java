package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.mount.PathGrantRebind;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Rebuilds the manifest a persisted session must resume with. Mirrors
 * {@code deserializeSandboxSessionStateEntry} in {@code runtime/sessionState.ts}, which the reference
 * keeps as one function so every guard runs in a fixed order before the client ever sees provider
 * state.
 *
 * <p>The order matters. Envelope identity first (version, backend, environment-preparation mode), then
 * the environment references, then the mount-authority rebind, then the host-path grants. A guard
 * that ran late would let a partially rebuilt manifest reach a backend.
 */
public final class SandboxSessionStateRehydration {

    private SandboxSessionStateRehydration() {}

    /**
     * Verifies the persisted state can be resumed and returns the manifest to resume it with, with
     * credentials and host-path grants rebound from the trusted manifest.
     *
     * @param requestedManifest manifest the caller asked to resume with; null falls back to
     *     {@code trustedManifest}
     * @param trustedManifest manifest this runtime verified as current
     * @param trustedManifestAlreadyResolved true when the caller already ran the trust check, where
     *     {@code requestedManifest} is that resolved manifest
     * @throws UserError when the envelope does not match the client or cannot describe a resumable run
     */
    public static Manifest rehydrate(
        SandboxClient client,
        SandboxSessionStateEnvelope state,
        Manifest requestedManifest,
        Manifest trustedManifest,
        boolean trustedManifestAlreadyResolved
    ) {
        SandboxSessionStateAssertions.assertEnvelope(client, state);
        if (Boolean.TRUE.equals(state.providerState()
            .get(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY))) {
            throw new UserError(
                "persisted sandbox session cannot be resumed because its mount authority is not "
                    + "restorable; create a fresh session instead.",
                null
            );
        }
        // The client gets first refusal on the trusted manifest: a provider hook may rewrite it, and
        // the drift check then compares the caller's request against what the provider actually trusts.
        Manifest clientResolvedTrusted = trustedManifestAlreadyResolved
            ? trustedManifest
            : ResumeManifestVerifier.resolveTrustedManifestForResume(client, trustedManifest);
        Manifest resumeTrusted = trustedManifestAlreadyResolved
            ? requestedManifest
            : ResumeManifestVerifier.resolveTrustedManifestForResume(
                requestedManifest == null ? clientResolvedTrusted : requestedManifest, clientResolvedTrusted);
        SandboxSessionStateAssertions.assertTrustedEnvironmentForPersistedReferences(
            state, resumeTrusted, !client.preparesEnvironment());
        if (client.preparesEnvironment() && resumeTrusted == null) {
            throw new UserError(
                "Client-owned environment preparation requires a current trusted manifest before "
                    + "resuming sandbox session state.",
                null
            );
        }

        List<String> redactedPaths =
            MountCredentialSanitizer.readCredentialPaths(state.providerState());
        Manifest manifest = resumeTrusted;
        if (!state.manifest().isEmpty()) {
            // The envelope keeps the manifest as a record. Rebuilding it gives the persisted topology,
            // whose credentials were stripped before persistence: rebind them from the trusted manifest
            // so the resumed session runs with current credentials instead of none.
            Manifest persistedManifest = ManifestRecords.deserialize(state.manifest());
            Manifest reboundManifest = LiveMountAuthority.rebindPersistedMountCredentials(
                persistedManifest, resumeTrusted, new LinkedHashSet<>(redactedPaths));
            // Prove the rebind actually restored authority before anything is resumed. The redaction
            // marker is dropped from the checked map because the rebind has consumed it; leaving it in
            // would report a state that still needs rebinding.
            Map<String, Object> stateWaitingOnRebind = new LinkedHashMap<>(state.providerState());
            stateWaitingOnRebind.remove(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS);
            MountSecurity.assertMountCredentialsRebound(stateWaitingOnRebind, reboundManifest);
            manifest = reboundManifest;
        }
        // Native host paths are runtime authority: they come back only from the trusted manifest, and a
        // grant that stays without one is refused rather than silently downgraded to an in-container
        // grant the sandbox cannot read.
        PathGrantRebind.Result grantsRebound = PathGrantRebind.rebind(
            manifest, resumeTrusted, false, false,
            new LinkedHashSet<>(stringList(
                state.providerState().get(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY))));
        PathGrantRebind.assertHostPathGrantsRebound(
            new LinkedHashSet<>(grantsRebound.unresolvedHostPathPaths()));
        return grantsRebound.manifest();
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().filter(item -> item instanceof String).map(String.class::cast).toList();
    }
}
