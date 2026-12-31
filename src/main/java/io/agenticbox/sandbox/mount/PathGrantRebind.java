package io.agenticbox.sandbox.mount;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rebinds path-grant host paths after a persisted manifest has been read back. Mirrors
 * {@code rebindPersistedPathGrants} and {@code assertHostPathGrantsRebound} in
 * {@code sandboxes/shared/manifestPersistence.ts}.
 *
 * <p>A native host path is runtime authority, not persisted state: it names a directory on the machine
 * that happened to run the session. Reading it back from state would let a caller point a resumed
 * session at an arbitrary host directory, so only the current trusted manifest may reintroduce it.
 */
public final class PathGrantRebind {

    /** Manifest key the runtime uses to remember which grant paths lost their host path. */
    public static final String REDACTED_HOST_PATH_GRANT_PATHS_KEY =
        "__openaiAgentsRedactedHostPathGrantPaths";

    private PathGrantRebind() {
    }

    /**
     * Outcome of a rebind: the manifest to use, plus the grant paths that still have no host path and
     * therefore must be treated as in-container grants.
     */
    public record Result(Manifest manifest, List<String> unresolvedHostPathPaths) {
        public Result {
            unresolvedHostPathPaths = unresolvedHostPathPaths == null
                ? List.of()
                : List.copyOf(unresolvedHostPathPaths);
        }
    }

    /**
     * Rebinds grant host paths from {@code trustedManifest}.
     *
     * @param replaceWithTrustedManifest take the trusted manifest wholesale (used when the persisted
     *     manifest is only topology, e.g. after a client-owned environment preparation)
     * @param replaceWithTrustedGrantSet take the trusted manifest's whole grant set instead of matching
     *     grant by grant
     * @param redactedHostPathPaths paths recorded as having lost their host path before persistence
     */
    public static Result rebind(Manifest persistedManifest, Manifest trustedManifest,
                                boolean replaceWithTrustedManifest, boolean replaceWithTrustedGrantSet,
                                Set<String> redactedHostPathPaths) {
        Set<String> redacted = new LinkedHashSet<>(
            redactedHostPathPaths == null ? Set.of() : redactedHostPathPaths);
        if (replaceWithTrustedManifest && trustedManifest != null) {
            Manifest replacement = LiveMountAuthority.cloneManifest(trustedManifest);
            LiveMountAuthority.copyTrustedMountCredentialRebindProvenance(replacement,
                persistedManifest);
            return new Result(replacement, List.of());
        }

        Map<String, SandboxPathGrant> trustedGrantsByPath = new LinkedHashMap<>();
        if (trustedManifest != null) {
            for (SandboxPathGrant grant : trustedManifest.extraPathGrants()) {
                trustedGrantsByPath.put(grant.path(), grant);
            }
        }

        List<SandboxPathGrant> grants = new ArrayList<>();
        if (replaceWithTrustedGrantSet && trustedManifest != null) {
            grants.addAll(trustedManifest.extraPathGrants());
            redacted = Set.of();
        } else {
            List<String> unmatched = new ArrayList<>();
            for (SandboxPathGrant grant : persistedManifest.extraPathGrants()) {
                SandboxPathGrant trusted = trustedGrantsByPath.get(grant.path());
                if (trusted == null) {
                    unmatched.add(grant.path());
                } else {
                    grants.add(trusted);
                }
            }
            if (!unmatched.isEmpty()) {
                throw new UserError(
                    "Sandbox session state contains path grants that are not present in the current "
                        + "trusted manifest: " + String.join(", ", unmatched)
                        + ". Define each grant in the current manifest before resuming.", null);
            }
        }

        Manifest rebound = Manifest.builder()
            .version(persistedManifest.version())
            .root(persistedManifest.root())
            .entries(persistedManifest.entries())
            .environment(persistedManifest.environment())
            .users(persistedManifest.users())
            .groups(persistedManifest.groups())
            .extraPathGrants(LiveMountAuthority.grantsAsInits(grants))
            .remoteMountCommandAllowlist(persistedManifest.remoteMountCommandAllowlist())
            .build();
        LiveMountAuthority.copyTrustedMountCredentialRebindProvenance(rebound, persistedManifest);

        Map<String, SandboxPathGrant> reboundByPath = new LinkedHashMap<>();
        for (SandboxPathGrant grant : rebound.extraPathGrants()) {
            reboundByPath.put(grant.path(), grant);
        }
        List<String> unresolved = new ArrayList<>();
        for (String path : redacted) {
            SandboxPathGrant grant = reboundByPath.get(path);
            if (grant == null || !grant.hasHostPath()) {
                unresolved.add(path);
            }
        }
        return new Result(rebound, unresolved);
    }

    /**
     * Rebuilds {@code manifest} with a different environment, keeping every other component and the
     * trusted-rebind provenance. Mirrors the reference's "replace {@code manifest.environment} with
     * the trusted manifest's own values" step in {@code prepareExplicitSessionStateForResume}, where
     * the environment entries are kept as written (references stay references) rather than resolved.
     */
    public static Manifest withEnvironment(Manifest manifest, Map<String, Environment> environment) {
        Manifest rebuilt = Manifest.builder()
            .version(manifest.version())
            .root(manifest.root())
            .entries(manifest.entries())
            .environment(environment)
            .users(manifest.users())
            .groups(manifest.groups())
            .extraPathGrants(LiveMountAuthority.grantsAsInits(manifest.extraPathGrants()))
            .remoteMountCommandAllowlist(manifest.remoteMountCommandAllowlist())
            .build();
        LiveMountAuthority.copyTrustedMountCredentialRebindProvenance(rebuilt, manifest);
        return rebuilt;
    }

    /**
     * Fails when persisted state is missing host paths it needs: resuming would silently turn a host
     * grant into an in-container grant the sandbox cannot read.
     */
    public static void assertHostPathGrantsRebound(Set<String> unresolvedHostPathPaths) {
        if (unresolvedHostPathPaths == null || unresolvedHostPathPaths.isEmpty()) {
            return;
        }
        throw new UserError(
            "Sandbox session state requires trusted hostPath values for these path grants: "
                + String.join(", ", unresolvedHostPathPaths)
                + ". Resume it through the Runner with a current manifest that defines each hostPath.",
            null);
    }
}
