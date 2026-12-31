package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.TypedMount;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.ManifestMountTarget;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Compares the manifest a caller asks to resume with the manifest the live session was created
 * from. Resuming must not be a way to hand new host paths or credentials to an existing container,
 * so the mount topology has to match exactly and credential-file environment names cannot be added
 * or repointed.
 *
 * <p>This is the JVM counterpart of {@code resolveTrustedManifestForResume}; it does not rebind
 * credentials (JVM mounts are resolved per-command rather than bound to live objects), it only
 * produces the trusted manifest or refuses.
 */
public final class ResumeManifestVerifier {

    private ResumeManifestVerifier() {}

    /**
     * Lets the client rebind the trusted manifest before any resume guard runs, mirroring the
     * reference's {@code resolveTrustedManifestForResume(client, manifest, options)}: a provider that
     * keeps host paths or credentials of its own can rewrite them here, and the result — not the
     * caller's copy — is what every later check compares against.
     *
     * <p>Credential boundaries are asserted on the resolved manifest, so a provider hook cannot widen
     * what reaches the sandbox. A null trusted manifest stays null: whether that is fatal depends on
     * the path (Docker refuses, others may not need one).</p>
     *
     * @return the resolved manifest, or null when there was none to resolve
     * @throws io.agenticbox.error.UserError when the resolved manifest exposes credentials
     */
    public static Manifest resolveTrustedManifestForResume(SandboxClient client, Manifest trustedManifest) {
        if (trustedManifest == null) {
            return null;
        }
        Manifest resolved = client == null
            ? trustedManifest
            : client.resolveTrustedManifestForResume(trustedManifest);
        if (resolved == null) {
            resolved = trustedManifest;
        }
        MountSecurity.validateMountCredentialBoundaries(resolved);
        return resolved;
    }

    /**
     * Returns the manifest to resume with (the trusted one, so a caller cannot widen scope), or throws
     * when the requested manifest drifted from it.
     */
    public static Manifest resolveTrustedManifestForResume(Manifest requested, Manifest trusted) {
        if (trusted == null) {
            throw new UserError("sandbox session resume requires the manifest the session was created with.");
        }
        if (requested == null) {
            return trusted;
        }
        if (!normalizeRoot(requested.root()).equals(normalizeRoot(trusted.root()))) {
            throw new UserError(
                "sandbox session resume root changed from \"" + trusted.root() + "\" to \"" + requested.root()
                    + "\"; a resumed session must keep the same root.");
        }
        if (requested.version() != trusted.version()) {
            throw new UserError(
                "sandbox session resume manifest version changed from " + trusted.version() + " to "
                    + requested.version() + ".");
        }

        Map<String, String> trustedMounts = describeMounts(trusted);
        Map<String, String> requestedMounts = describeMounts(requested);
        for (Map.Entry<String, String> mount : trustedMounts.entrySet()) {
            String actual = requestedMounts.get(mount.getKey());
            if (actual == null) {
                throw new UserError(
                    "sandbox session resume dropped mount \"" + mount.getKey()
                        + "\"; existing mounts cannot be removed while resuming.");
            }
            if (!actual.equals(mount.getValue())) {
                throw new UserError(
                    "sandbox session resume changed mount \"" + mount.getKey() + "\" from " + mount.getValue()
                        + " to " + actual + ".");
            }
        }
        for (String added : requestedMounts.keySet()) {
            if (!trustedMounts.containsKey(added)) {
                throw new UserError(
                    "sandbox session resume added mount \"" + added
                        + "\"; a resumed session cannot gain mounts.");
            }
        }

        for (String name : requested.environment().keySet()) {
            if (!MountCredentialSanitizer.isMountCredentialFileEnvironmentName(name)) {
                continue;
            }
            if (!trusted.environment().containsKey(name)) {
                throw new UserError(
                    "sandbox session resume added credential environment \"" + name + "\".");
            }
        }
        return trusted;
    }

    /** Stable description of every mount target: mount path, read-only flag and strategy kind. */
    private static Map<String, String> describeMounts(Manifest manifest) {
        Map<String, String> mounts = new TreeMap<>();
        for (ManifestMountTarget target : manifest.mountTargets()) {
            mounts.put(target.logicalPath(), describe(target.entry(), target.mountPath()));
        }
        return mounts;
    }

    private static String describe(Entry entry, String mountPath) {
        StringBuilder text = new StringBuilder();
        text.append(normalizeMountPath(mountPath)).append(' ').append(entry.type());
        if (entry instanceof TypedMount typed) {
            text.append(" provider=").append(typed.provider());
            text.append(" readOnly=").append(Boolean.TRUE.equals(typed.readOnly()));
            text.append(" strategy=").append(strategyKind(typed.mountStrategy()));
        } else if (entry instanceof io.agenticbox.sandbox.entries.MountEntry mount) {
            text.append(" provider=").append(mount.provider());
            text.append(" readOnly=").append(Boolean.TRUE.equals(mount.readOnly()));
            text.append(" strategy=").append(strategyKind(mount.mountStrategy()));
        }
        return text.toString();
    }

    private static String strategyKind(MountStrategy strategy) {
        if (strategy == null) {
            return "none";
        }
        if (strategy.patternType() != null) {
            return strategy.patternType();
        }
        return strategy.type() == null ? "none" : strategy.type();
    }

    private static String normalizeRoot(String root) {
        if (root == null || root.isBlank()) {
            return "/";
        }
        String trimmed = root.strip();
        while (trimmed.length() > 1 && trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String normalizeMountPath(String mountPath) {
        String normalized = normalizeRoot(mountPath);
        return normalized;
    }

    /** Mount targets keyed by logical path, used by tests and diagnostics. */
    public static Map<String, String> mountTopology(Manifest manifest) {
        return manifest == null ? Map.of() : new LinkedHashMap<>(describeMounts(manifest));
    }

    /**
     * Builds the authority a client-prepared manifest is allowed to carry: topology, users and groups
     * come from the provider manifest, while environment, path grants, the remote-mount allowlist and
     * the in-container credential exposure policy come from the trusted manifest. Mirrors
     * {@code mergeClientPreparedManifestAuthority}.
     */
    public static Manifest mergeClientPreparedManifestAuthority(Manifest providerManifest,
                                                               Manifest trustedManifest) {
        Manifest merged = Manifest.builder()
            .version(providerManifest.version())
            .root(providerManifest.root())
            .entries(new LinkedHashMap<>(providerManifest.entries()))
            .environment(new LinkedHashMap<>(trustedManifest.environment()))
            .users(List.copyOf(providerManifest.users()))
            .groups(List.copyOf(providerManifest.groups()))
            .extraPathGrants(trustedManifest.extraPathGrants().stream()
                .map(SandboxPathGrantInit::from)
                .toList())
            .remoteMountCommandAllowlist(List.copyOf(trustedManifest.remoteMountCommandAllowlist()))
            .build();
        LiveMountAuthority.replaceMountCredentialExposurePolicy(merged, trustedManifest);
        return merged;
    }

    /**
     * Returns true when two trusted manifests give the same client-prepared manifest the same
     * authority. Environment entries are compared by whether they are resolver-backed: the JVM has no
     * way to compare closure identity, and comparing everything else catches the mismatch that
     * matters for resuming a session under a different trusted configuration.
     */
    public static boolean clientPreparedManifestAuthoritiesMatch(Manifest providerManifest,
                                                                Manifest leftTrustedManifest,
                                                                Manifest rightTrustedManifest) {
        Manifest left = mergeClientPreparedManifestAuthority(providerManifest, leftTrustedManifest);
        Manifest right = mergeClientPreparedManifestAuthority(providerManifest, rightTrustedManifest);
        Set<String> environmentKeys = new java.util.TreeSet<>();
        environmentKeys.addAll(left.environment().keySet());
        environmentKeys.addAll(right.environment().keySet());
        for (String key : environmentKeys) {
            Environment leftValue = left.environment().get(key);
            Environment rightValue = right.environment().get(key);
            boolean leftResolver = leftValue != null && leftValue.hasResolver();
            boolean rightResolver = rightValue != null && rightValue.hasResolver();
            if (leftResolver != rightResolver) {
                return false;
            }
        }
        return preparedAuthoritySignature(left).equals(preparedAuthoritySignature(right));
    }

    private static String preparedAuthoritySignature(Manifest manifest) {
        StringBuilder signature = new StringBuilder();
        manifest.environment().entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .forEach(entry -> signature.append("env:").append(entry.getKey()).append('=')
                .append(entry.getValue().hasResolver() ? "<resolver>" : entry.getValue().resolve())
                .append('\n'));
        manifest.extraPathGrants().stream()
            .sorted(Comparator.comparing(SandboxPathGrant::path))
            .forEach(grant -> signature.append("grant:").append(grant.path()).append('|')
                .append(grant.hostPath()).append('|').append(grant.readOnly()).append('|')
                .append(grant.description()).append('\n'));
        manifest.remoteMountCommandAllowlist()
            .forEach(command -> signature.append("allow:").append(command).append('\n'));
        for (ManifestMountTarget target : manifest.mountTargets()) {
            signature.append("exposure:").append(target.mountPath()).append('|')
                .append(manifest.acknowledgesInContainerMountCredentialExposure(
                    target.mountPath(), "mount_scoped")).append('|')
                .append(manifest.acknowledgesInContainerMountCredentialExposure(
                    target.mountPath(), "broad")).append('\n');
        }
        return signature.toString();
    }
}
