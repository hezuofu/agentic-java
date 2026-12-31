package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.mount.PathGrantRebind;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Rebuilds caller-supplied session state before it is resumed. Mirrors
 * {@code prepareExplicitSessionStateForResume} in {@code runtime/manager.ts}.
 *
 * <p>Explicit state arrives from the caller rather than from this runtime's own persisted state, so it
 * is treated as untrusted input: the manifest topology is kept, but every piece of authority a sandbox
 * actually runs with — mount credentials, host-path grants, the environment — is taken from the
 * current trusted manifest. Nothing from the caller's copy is reused for authority.
 */
public final class SandboxExplicitSessionState {

    private SandboxExplicitSessionState() {}

    /** Trusted manifest, the manifest to resume with, and the environment the sandbox will see. */
    public record Prepared(
        Manifest trustedManifest, Manifest resumeManifest, Map<String, String> environment
    ) {
        public Prepared {
            Objects.requireNonNull(trustedManifest, "trustedManifest must not be null");
            Objects.requireNonNull(resumeManifest, "resumeManifest must not be null");
            environment = environment == null ? Map.of() : Map.copyOf(environment);
        }
    }

    /**
     * Verifies caller-supplied state may be resumed and rebuilds it against {@code trustedManifest}.
     *
     * @param trustedManifest manifest this runtime verified as current
     * @param trustedManifestAlreadyResolved true when the caller already ran the trust check; the
     *     trusted manifest is then used as-is instead of being re-verified against the request
     * @throws UserError when the client cannot resume or the state cannot be resumed safely
     * @throws SandboxMountError when the persisted mount authority disagrees with the trusted manifest
     */
    public static Prepared prepare(
        SandboxClient client,
        SandboxSessionStateEnvelope persistedState,
        Manifest trustedManifest,
        boolean trustedManifestAlreadyResolved
    ) {
        Objects.requireNonNull(client, "client must not be null");
        Objects.requireNonNull(persistedState, "persistedState must not be null");
        if (!(client instanceof SandboxResumeClient)) {
            throw new UserError(
                "Sandbox client must implement resume() to restore sandbox session state.", null);
        }

        // Provider policy first: a backend may refuse resume outright, before any manifest work.
        if (client.serializedSessionStateRequiresFreshCreation()) {
            throw new UserError(
                "This sandbox provider cannot safely resume persisted session state. Create a fresh "
                    + "sandbox from current trusted configuration.",
                null
            );
        }
        client.validateSessionStateForResume(persistedState);

        Manifest persistedManifest = ManifestRecords.deserialize(persistedState.manifest());
        // A client-prepared backend arrives with its trusted manifest already resolved by the caller —
        // the provider may rewrite host paths or credentials, and a rewrite can introduce in-container
        // exposure — so the policy checks run on the resolved copy. A hosted backend resolves only after
        // the policy checks, which keep looking at the caller's manifest as the reference does.
        Manifest resolvedTrusted = client.preparesEnvironment()
            ? resolveTrusted(client, trustedManifest, trustedManifestAlreadyResolved)
            : null;
        Manifest manifestForPolicy =
            client.preparesEnvironment() && resolvedTrusted != null
                ? resolvedTrusted
                : trustedManifest == null ? persistedManifest : trustedManifest;
        if (MountSecurity.manifestHasInContainerMounts(manifestForPolicy)
            || LiveMountAuthority.manifestHasNonResumableMountAuthority(manifestForPolicy)
            || MountSecurity.manifestHasInContainerMounts(persistedManifest)
            || LiveMountAuthority.manifestHasNonResumableMountAuthority(persistedManifest)) {
            throw new UserError(
                "Sandbox session state with in-container mounts cannot be resumed safely. Create a "
                    + "fresh sandbox from the current trusted manifest.",
                null
            );
        }

        if (!client.preparesEnvironment()) {
            resolvedTrusted = resolveTrusted(client, trustedManifest, trustedManifestAlreadyResolved);
        }
        if (resolvedTrusted == null) {
            throw new UserError(
                "Sandbox session state requires a current trusted manifest before it can be resumed.",
                null
            );
        }

        if ("docker".equals(client.backendId()) && !client.preparesEnvironment()) {
            for (String key : persistedManifest.environment().keySet()) {
                if (!resolvedTrusted.environment().containsKey(key)) {
                    throw new UserError(
                        "Docker sandbox session state cannot be resumed because the current trusted "
                            + "manifest removes an environment variable. Start a fresh session from a "
                            + "snapshot instead.",
                        null
                    );
                }
            }
        }

        Manifest topologyRebound = LiveMountAuthority.rebindPersistedMountCredentials(
            persistedManifest, resolvedTrusted, credentialPaths(persistedState));
        MountSecurity.assertMountCredentialsRebound(
            withoutRedactionMarker(persistedState.providerState()), topologyRebound);

        // Compare the rebound manifest, not the caller's copy: a persisted manifest record never keeps
        // credentials (they are stripped before writing), so comparing it directly would refuse every
        // mount-bearing state. After rebinding, the topology and strategy must still agree with trusted
        // configuration — that is what this guard is for.
        if (!LiveMountAuthority.liveMountCredentialAuthorityMatches(topologyRebound, resolvedTrusted)) {
            throw new SandboxMountError(
                "Sandbox session state mount authority does not match the current trusted manifest. "
                    + "Create a fresh sandbox from current trusted configuration.",
                null,
                SandboxErrorCode.MOUNT_CONFIG_INVALID
            );
        }

        // Options can invalidate state the manifest checks would accept (a different home region, a
        // rotated endpoint). Fail here rather than let the backend discover it mid-resume.
        if (client.requiresFreshCreationForOptions(persistedState)) {
            throw new UserError(
                "The current sandbox options make the persisted session state unsafe to resume. Create "
                    + "a fresh sandbox from current trusted configuration.",
                null
            );
        }

        Set<String> redactedGrants = redactedPathGrants(persistedState);
        if (client.preparesEnvironment()) {
            // The client owns environment preparation, so the manifest keeps the caller's topology and
            // only the grants are rebound; the client materializes its own environment.
            MountSecurity.validateMountCredentialBoundaries(resolvedTrusted);
            MountSecurity.validateMountEnvironmentCredentialBoundaries(
                resolvedTrusted, Map.of(), true);
            PathGrantRebind.Result grants = PathGrantRebind.rebind(
                topologyRebound, resolvedTrusted, "docker".equals(client.backendId()), false, redactedGrants);
            MountSecurity.assertMountCredentialsRebound(
                withoutRedactionMarker(persistedState.providerState()), grants.manifest());
            PathGrantRebind.assertHostPathGrantsRebound(new LinkedHashSet<>(grants.unresolvedHostPathPaths()));
            // The rebound result is only a proof that the caller's grants can be re-derived; the resumed
            // state itself is left alone because the client rebinds on its side. What the client gets is
            // the trusted manifest as the authority source — handing it the rebound copy instead would
            // smuggle the caller's own topology back in as if this runtime had vouched for it.
            Map<String, String> environment = resumeEnvironment(client, resolvedTrusted);
            return new Prepared(resolvedTrusted, resolvedTrusted, environment);
        }

        // Environment preparation is hosted here: materialize the trusted environment, take it
        // wholesale into the manifest, then rebind credentials against it a second time — the first
        // pass could only pair credentials with placeholders.
        Map<String, String> environment = resumeEnvironment(client, resolvedTrusted);
        Manifest materialized = withEnvironment(resolvedTrusted, environment);
        Manifest credentialRebound = LiveMountAuthority.rebindPersistedMountCredentials(
            topologyRebound, materialized, credentialPaths(persistedState));
        PathGrantRebind.Result grants = PathGrantRebind.rebind(
            credentialRebound, materialized, "docker".equals(client.backendId()), false, redactedGrants);
        MountSecurity.assertMountCredentialsRebound(
            withoutRedactionMarker(persistedState.providerState()), grants.manifest());
        MountSecurity.validateMountCredentialBoundaries(grants.manifest());
        MountSecurity.validateMountEnvironmentCredentialBoundaries(
            grants.manifest(), new LinkedHashMap<>(environment), false);
        PathGrantRebind.assertHostPathGrantsRebound(new LinkedHashSet<>(grants.unresolvedHostPathPaths()));
        // The resumed manifest carries the materialized environment even when the persisted one had a
        // stale copy: the sandbox must boot with the values this run resolves, not last run's.
        return new Prepared(materialized, withEnvironment(grants.manifest(), environment), environment);
    }

    /**
     * Trusted values win over provider defaults, mirroring the reference's
     * {@code {...client.resolveTrustedEnvironmentForResume?.(...), ...trustedEnvironment}} spread order.
     */
    private static Map<String, String> resumeEnvironment(SandboxClient client, Manifest trustedManifest) {
        Map<String, String> trustedEnvironment = trustedManifest.resolveEnvironment(Map.of());
        Map<String, String> providerDefaults = client.resolveTrustedEnvironmentForResume(trustedEnvironment);
        Map<String, String> merged = new LinkedHashMap<>();
        if (providerDefaults != null) {
            merged.putAll(providerDefaults);
        }
        merged.putAll(trustedEnvironment);
        return merged;
    }

    private static Manifest resolveTrusted(SandboxClient client, Manifest trustedManifest,
                                          boolean alreadyResolved) {
        return alreadyResolved
            ? trustedManifest
            : ResumeManifestVerifier.resolveTrustedManifestForResume(client, trustedManifest);
    }

    private static Set<String> credentialPaths(SandboxSessionStateEnvelope state) {
        return new LinkedHashSet<>(io.agenticbox.sandbox.mount.MountCredentialSanitizer
            .readCredentialPaths(state.providerState()));
    }

    private static Set<String> redactedPathGrants(SandboxSessionStateEnvelope state) {
        Object value = state.providerState().get(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY);
        Set<String> paths = new LinkedHashSet<>();
        if (value instanceof Iterable<?> items) {
            for (Object item : items) {
                if (item instanceof String path) {
                    paths.add(path);
                }
            }
        }
        return paths;
    }

    private static Map<String, Object> withoutRedactionMarker(Map<String, Object> providerState) {
        Map<String, Object> cleaned = new LinkedHashMap<>(providerState);
        cleaned.remove(io.agenticbox.sandbox.mount.MountCredentialSanitizer
            .KEY_REDACTED_MOUNT_CREDENTIAL_PATHS);
        return cleaned;
    }

    /** Copies {@code manifest} with its environment replaced by materialized values. */
    static Manifest withEnvironment(Manifest manifest, Map<String, String> environment) {
        Manifest.Builder builder =
            manifest.toBuilder().environment(new LinkedHashMap<String, io.agenticbox.sandbox.manifest.Environment>());
        for (Map.Entry<String, String> entry : environment.entrySet()) {
            builder.putEnvironment(entry.getKey(), entry.getValue());
        }
        return builder.build();
    }
}
