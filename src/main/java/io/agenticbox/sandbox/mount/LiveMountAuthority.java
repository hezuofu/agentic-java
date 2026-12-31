package io.agenticbox.sandbox.mount;

import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestMountTarget;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import io.agenticbox.sandbox.shared.StableJson;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Object-identity bookkeeping for mount authority, mirroring the live-authority half of
 * {@code mountSecurity.ts}.
 *
 * <p>The TS implementation attaches authority to manifest objects with {@code WeakMap}s: a manifest that
 * was actually materialized into a live sandbox, and the credentials it really used, are remembered per
 * object identity rather than per serialized content. Java has no {@code WeakMap}; this class uses
 * {@link IdentityHashMap}s and documents one deliberate difference: entries are never collected
 * automatically, so a long-lived runtime must call {@link #forget(Manifest)} (or reuse manifests) to
 * avoid retaining abandoned manifests.
 *
 * <p>Authority is tracked in three layers:
 *
 * <ul>
 *   <li><em>credential authority</em>: which credential values were resolved into the live sandbox;</li>
 *   <li><em>environment authority</em>: the credential environment signature resolved at creation;</li>
 *   <li><em>runtime authority</em>: per-provider signatures captured at run time.</li>
 * </ul>
 */
public final class LiveMountAuthority {

    private static final Map<Manifest, Map<String, String>> VALIDATED_EFFECTIVE_PATHS =
        new IdentityHashMap<>();
    private static final Map<Manifest, Manifest> CREDENTIAL_AUTHORITY = new IdentityHashMap<>();
    private static final Map<Manifest, String> ENVIRONMENT_AUTHORITY = new IdentityHashMap<>();
    private static final Map<Manifest, Map<Object, String>> RUNTIME_AUTHORITY = new IdentityHashMap<>();
    private static final Set<Manifest> PERSISTED_TOPOLOGY_MANIFESTS =
        Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Set<Manifest> TRUSTED_CREDENTIAL_REBOUND =
        Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Map<Manifest, List<String>> PENDING_CREDENTIAL_PATHS =
        new IdentityHashMap<>();

    private LiveMountAuthority() {
    }

    /** Clears every registry entry for {@code manifest} (the manual weak-reference drop). */
    public static synchronized void forget(Manifest manifest) {
        VALIDATED_EFFECTIVE_PATHS.remove(manifest);
        PENDING_CREDENTIAL_PATHS.remove(manifest);
        CREDENTIAL_AUTHORITY.remove(manifest);
        ENVIRONMENT_AUTHORITY.remove(manifest);
        RUNTIME_AUTHORITY.remove(manifest);
        PERSISTED_TOPOLOGY_MANIFESTS.remove(manifest);
        TRUSTED_CREDENTIAL_REBOUND.remove(manifest);
    }

    /** Records the effective (validated) mount path resolved for a logical entry path. */
    public static synchronized void recordValidatedMountEffectivePath(
        Manifest manifest, String logicalPath, String effectivePath
    ) {
        Map<String, String> paths = new LinkedHashMap<>(
            VALIDATED_EFFECTIVE_PATHS.getOrDefault(manifest, Map.of()));
        paths.put(logicalPath, effectivePath);
        VALIDATED_EFFECTIVE_PATHS.put(manifest, paths);
    }

    /** Copies validated effective paths from {@code sources} onto {@code target}. */
    public static synchronized void copyValidatedMountEffectivePaths(Manifest target,
                                                                    Manifest... sources) {
        Map<String, String> paths = new LinkedHashMap<>();
        for (Manifest source : sources) {
            paths.putAll(VALIDATED_EFFECTIVE_PATHS.getOrDefault(source, Map.of()));
        }
        if (!paths.isEmpty()) {
            VALIDATED_EFFECTIVE_PATHS.put(target, paths);
        }
    }

    /** Marks a manifest as the source of persisted mount topology (it went through serialization). */
    public static synchronized void recordPersistedMountTopology(Manifest manifest) {
        PERSISTED_TOPOLOGY_MANIFESTS.add(manifest);
    }

    /** True when {@code manifest} came out of persisted session state rather than a live create. */
    public static synchronized boolean isPersistedMountTopology(Manifest manifest) {
        return manifest != null && PERSISTED_TOPOLOGY_MANIFESTS.contains(manifest);
    }

    /** Records the logical paths whose credentials were redacted before persistence. */
    public static synchronized void recordPendingMountCredentialPaths(Manifest manifest,
                                                                      List<String> paths) {
        if (manifest == null || paths == null || paths.isEmpty()) {
            return;
        }
        PENDING_CREDENTIAL_PATHS.put(manifest, List.copyOf(new LinkedHashSet<>(paths)));
    }

    /** The logical paths whose credentials were redacted when {@code manifest} was persisted. */
    public static synchronized List<String> pendingMountCredentialPaths(Manifest manifest) {
        return PENDING_CREDENTIAL_PATHS.getOrDefault(manifest, List.of());
    }

    /**
     * Builds the manifest a freshly created session is trusted with: the session keeps its own root,
     * entries, users, groups and extra grants, while the environment, the remote-mount command
     * allowlist and the credential-exposure policy come from the caller's trusted manifest.
     * Mirrors {@code manifestWithTrustedRuntimePolicies} in {@code runtime/manager.ts}.
     *
     * <p>The split exists because a provider may add its own entries while still reporting the
     * environment it was given; taking the environment from the runner's manifest keeps the runtime
     * policies — and therefore credential authority — comparable on later resumes.</p>
     */
    public static Manifest manifestWithTrustedRuntimePolicies(
        Manifest manifest, Manifest trustedManifest
    ) {
        java.util.Objects.requireNonNull(manifest, "manifest");
        java.util.Objects.requireNonNull(trustedManifest, "trustedManifest");
        Manifest.Builder builder = Manifest.builder()
            .version(manifest.version())
            .root(manifest.root())
            .entries(new LinkedHashMap<>(manifest.entries()))
            .environment(new LinkedHashMap<>(trustedManifest.environment()))
            .users(List.copyOf(manifest.users()))
            .groups(List.copyOf(manifest.groups()))
            .extraPathGrants(manifest.extraPathGrants().stream()
                .map(io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit::from)
                .toList())
            .remoteMountCommandAllowlist(List.copyOf(trustedManifest.remoteMountCommandAllowlist()));
        Manifest merged = builder.build();
        Map<String, Set<String>> policy = trustedManifest.inContainerMountCredentialExposurePolicy();
        if (!policy.isEmpty()) {
            merged = merged.replaceInContainerMountCredentialExposurePolicy(policy);
        }
        return merged;
    }

    /**
     * Records that {@code target} resolves the same credential authority as {@code source}, which is
     * what happens when a manifest is cloned or rebound for a live session.
     */
    public static synchronized void recordLiveMountCredentialAuthority(Manifest target,
                                                                      Manifest source) {
        Manifest authoritySource = CREDENTIAL_AUTHORITY.getOrDefault(source, source);
        Manifest authority = cloneManifest(authoritySource);
        copyValidatedMountEffectivePaths(authority, authoritySource);
        CREDENTIAL_AUTHORITY.put(target, authority);
        String environmentAuthority = ENVIRONMENT_AUTHORITY.get(source);
        if (environmentAuthority != null) {
            ENVIRONMENT_AUTHORITY.put(target, environmentAuthority);
        }
        Map<Object, String> runtimeAuthority = RUNTIME_AUTHORITY.get(source);
        if (runtimeAuthority != null) {
            RUNTIME_AUTHORITY.put(target, new LinkedHashMap<>(runtimeAuthority));
        }
    }

    /** Captures a run-time signature for one provider key, e.g. the resolved remote-mount command. */
    public static synchronized void captureLiveMountRuntimeAuthority(Manifest manifest, Object key,
                                                                    String signature) {
        Map<Object, String> authority = new LinkedHashMap<>(
            RUNTIME_AUTHORITY.getOrDefault(manifest, Map.of()));
        authority.put(key, signature);
        RUNTIME_AUTHORITY.put(manifest, authority);
    }

    /** Returns true when the captured run-time signature for {@code key} is still {@code signature}. */
    public static synchronized boolean liveMountRuntimeAuthorityMatches(Manifest manifest, Object key,
                                                                       String signature) {
        Map<Object, String> authority = RUNTIME_AUTHORITY.get(manifest);
        return authority != null && java.util.Objects.equals(authority.get(key), signature);
    }

    /** Captures the current credential authority of a live manifest, optionally with its environment. */
    public static synchronized void captureLiveMountCredentialAuthority(Manifest manifest,
                                                                       Map<String, String> environment) {
        Manifest authority = cloneManifest(manifest);
        copyValidatedMountEffectivePaths(authority, manifest);
        CREDENTIAL_AUTHORITY.put(manifest, authority);
        if (environment != null) {
            captureLiveMountEnvironmentAuthority(manifest, environment);
        }
    }

    /** Captures the credential environment signature resolved when the sandbox was created. */
    public static synchronized void captureLiveMountEnvironmentAuthority(Manifest manifest,
                                                                        Map<String, String> environment) {
        ENVIRONMENT_AUTHORITY.put(manifest,
            mountCredentialEnvironmentAuthoritySignature(manifest,
                environment == null ? Map.of() : environment));
    }

    /**
     * Captures credential authority only when none was recorded yet, so repeated turns reuse the
     * authority of the session that is actually running.
     */
    public static synchronized void captureLiveMountCredentialAuthorityIfAbsent(
        Manifest manifest, Map<String, String> environment
    ) {
        if (!CREDENTIAL_AUTHORITY.containsKey(manifest)) {
            captureLiveMountCredentialAuthority(manifest, environment);
        } else if (environment != null && !ENVIRONMENT_AUTHORITY.containsKey(manifest)) {
            ENVIRONMENT_AUTHORITY.put(manifest,
                mountCredentialEnvironmentAuthoritySignature(manifest, environment));
        }
    }

    /**
     * Replaces {@code target}'s in-container credential exposure policy with a copy of
     * {@code source}'s, dropping the policy entirely when the source has none. The policy is
     * authority, not topology: a rebound manifest must inherit it from the trusted manifest rather
     * than from whatever the persisted record happened to keep.
     */
    public static void replaceMountCredentialExposurePolicy(Manifest target, Manifest source) {
        target.replaceInContainerMountCredentialExposurePolicy(
            source == null ? Map.of() : source.inContainerMountCredentialExposurePolicy());
    }

    /** Carries rebind provenance so a rebound manifest is never treated as original topology. */
    public static synchronized void copyTrustedMountCredentialRebindProvenance(Manifest target,
                                                                              Manifest source) {
        if (TRUSTED_CREDENTIAL_REBOUND.contains(source)) {
            TRUSTED_CREDENTIAL_REBOUND.add(target);
        }
    }

    /** Returns true when {@code manifest} is a manifest produced by credential rebinding. */
    public static synchronized boolean isTrustedCredentialRebound(Manifest manifest) {
        return TRUSTED_CREDENTIAL_REBOUND.contains(manifest);
    }

    /**
     * Returns true when the live manifest still carries the mount topology and credential authority of
     * the trusted manifest. A topology mismatch is reported as {@code false} rather than thrown, matching
     * TS, because callers use this as a gate and report their own error.
     */
    public static synchronized boolean liveMountCredentialAuthorityMatches(Manifest liveManifest,
                                                                         Manifest trustedManifest) {
        Map<String, Entry> liveMounts = mountsByLogicalPath(liveManifest);
        Map<String, Entry> trustedMounts = mountsByLogicalPath(trustedManifest);
        try {
            assertMatchingMountTopology(liveManifest, trustedManifest, liveMounts, trustedMounts);
        } catch (SandboxMountError error) {
            return false;
        }
        Manifest authority = CREDENTIAL_AUTHORITY.getOrDefault(liveManifest, liveManifest);
        return mountCredentialAuthoritySignature(authority, authority)
            .equals(mountCredentialAuthoritySignature(trustedManifest, authority));
    }

    /** Throws unless the live session still carries the mount authority of {@code candidateManifest}. */
    public static synchronized void assertLiveMountCredentialAuthorityMatches(
        Manifest liveManifest, Manifest candidateManifest
    ) {
        if (liveMountCredentialAuthorityMatches(liveManifest, candidateManifest)) {
            return;
        }
        throw new SandboxMountError(
            "Sandbox mount authority does not match the active session. Route topology changes through "
                + "materializeEntry() or applyManifest(), or create a fresh sandbox session.",
            null,
            SandboxErrorCode.MOUNT_CONFIG_INVALID);
    }

    /** Returns true when the live session resolved the same credential environment as trusted config. */
    public static synchronized boolean liveMountEnvironmentAuthorityMatches(
        Manifest liveManifest, Manifest trustedManifest, Map<String, String> trustedEnvironment
    ) {
        String trustedAuthority = mountCredentialEnvironmentAuthoritySignature(trustedManifest,
            trustedEnvironment == null ? Map.of() : trustedEnvironment);
        String liveAuthority = ENVIRONMENT_AUTHORITY.get(liveManifest);
        if (liveAuthority == null) {
            liveAuthority = mountCredentialEnvironmentAuthoritySignature(liveManifest, Map.of());
        }
        return liveAuthority.equals(trustedAuthority);
    }

    /** Throws unless the live session resolved the same credential environment as trusted config. */
    public static synchronized void assertLiveMountEnvironmentAuthorityMatches(
        Manifest liveManifest, Manifest trustedManifest, Map<String, String> trustedEnvironment
    ) {
        if (liveMountEnvironmentAuthorityMatches(liveManifest, trustedManifest, trustedEnvironment)) {
            return;
        }
        throw new SandboxMountError(
            "Sandbox mount environment authority does not match the active session. Create a fresh "
                + "sandbox session from current trusted configuration.",
            null,
            SandboxErrorCode.MOUNT_CONFIG_INVALID);
    }

    /**
     * Guards manifest mutation of a live sandbox: existing mounts may not be removed or replaced, and
     * the root may not move. New mounts are allowed.
     */
    public static void assertExistingMountTopologyPreserved(Manifest currentManifest,
                                                            Manifest nextManifest) {
        Map<String, Entry> currentMounts = mountsByLogicalPath(currentManifest);
        if (currentMounts.isEmpty()) {
            return;
        }
        Map<String, Entry> nextMounts = mountsByLogicalPath(nextManifest);
        List<String> changedPaths = new ArrayList<>();
        for (Map.Entry<String, Entry> current : currentMounts.entrySet()) {
            Entry nextMount = nextMounts.get(current.getKey());
            if (nextMount == null
                || !StableJson.stringify(redactMountCredentialsForPersistence(current.getValue()))
                    .equals(StableJson.stringify(
                        redactMountCredentialsForPersistence(nextMount)))) {
                changedPaths.add(current.getKey());
            }
        }
        Collections.sort(changedPaths);
        if (!java.util.Objects.equals(currentManifest.root(), nextManifest.root())
            || !changedPaths.isEmpty()) {
            throw new SandboxMountError(
                "Active sandbox mounts cannot be removed or replaced by a manifest mutation"
                    + (changedPaths.isEmpty() ? "" : ": " + String.join(", ", changedPaths))
                    + ". Create a fresh sandbox session instead.",
                null,
                SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
    }

    /**
     * Rebuilds a persisted manifest so its mount entries carry the credentials of the current trusted
     * manifest, refusing any topology or credential-authority change.
     *
     * <p>The JVM equivalent of "restore credential fields into the persisted record" is to take the
     * trusted mount entry for each credential path: the topology assertion already proved the redacted
     * records identical at those paths, so the only difference left is the credentials themselves.
     *
     * @param credentialPaths logical paths whose credentials were redacted before persistence
     */
    public static synchronized Manifest rebindPersistedMountCredentials(
        Manifest persistedManifest, Manifest trustedManifest, Set<String> credentialPaths
    ) {
        Set<String> paths = new LinkedHashSet<>(credentialPaths == null ? Set.of() : credentialPaths);
        paths.addAll(pendingMountCredentialPaths(persistedManifest));
        Map<String, Entry> persistedMounts = mountsByLogicalPath(persistedManifest);
        for (String path : paths) {
            if (!persistedMounts.containsKey(path)) {
                throw new SandboxMountError(
                    "Persisted sandbox mount credential marker contains an invalid path.",
                    null,
                    SandboxErrorCode.MOUNT_CONFIG_INVALID);
            }
        }
        if (trustedManifest == null) {
            if (paths.isEmpty()
                && (!PERSISTED_TOPOLOGY_MANIFESTS.contains(persistedManifest)
                    || persistedMounts.isEmpty())) {
                return persistedManifest;
            }
            throw new SandboxMountError(
                "Sandbox session state contains mount topology that requires a current trusted manifest "
                    + "before resume.",
                null,
                SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }

        Map<String, Entry> trustedMounts = mountsByLogicalPath(trustedManifest);
        if (PERSISTED_TOPOLOGY_MANIFESTS.contains(persistedManifest)
            && manifestHasNonResumableMountAuthority(trustedManifest)) {
            throw new SandboxMountError(
                "Sandbox session state contains opaque mount authority that cannot be validated after "
                    + "persistence. Create a fresh sandbox from current trusted configuration.",
                null,
                SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
        assertMatchingMountTopology(persistedManifest, trustedManifest, persistedMounts, trustedMounts);
        for (String path : paths) {
            Map<String, Object> trustedRecord = MountEntryRecords.toRecord(trustedMounts.get(path));
            if (MountCredentialFields.configuredFields(trustedRecord).isEmpty()) {
                throw new SandboxMountError(
                    "Current trusted manifest no longer provides credential authority for persisted mount "
                        + "entry: " + path + ". Create a fresh sandbox from current trusted "
                        + "configuration.",
                    null,
                    SandboxErrorCode.MOUNT_CONFIG_INVALID);
            }
        }

        Map<String, Entry> reboundEntries = new LinkedHashMap<>(persistedManifest.entries());
        for (String path : trustedMounts.keySet()) {
            Entry trustedEntry = trustedMounts.get(path);
            Entry persistedEntry = reboundEntries.get(path);
            if (persistedEntry != null && MountEntryRecords.isMount(persistedEntry)) {
                reboundEntries.put(path, trustedEntry);
            }
        }
        Manifest rebound = Manifest.builder()
            .version(persistedManifest.version())
            .root(persistedManifest.root())
            .entries(reboundEntries)
            .environment(persistedManifest.environment())
            .users(persistedManifest.users())
            .groups(persistedManifest.groups())
            .extraPathGrants(grantsAsInits(persistedManifest.extraPathGrants()))
            .remoteMountCommandAllowlist(persistedManifest.remoteMountCommandAllowlist())
            .build();
        copyValidatedMountEffectivePaths(rebound, persistedManifest, trustedManifest);
        // Exposure policy is authority, not topology: it comes from the trusted manifest so a record
        // that lost its acknowledgements cannot silently regain them by resuming.
        replaceMountCredentialExposurePolicy(rebound, trustedManifest);
        TRUSTED_CREDENTIAL_REBOUND.add(rebound);
        return rebound;
    }

    /** True when any entry of {@code manifest} carries authority that cannot survive persistence. */
    public static boolean manifestHasNonResumableMountAuthority(Manifest manifest) {
        for (Entry entry : manifest.entries().values()) {
            if (MountEntryRecords.isMount(entry)
                && MountAuthorityAnalyzer.mountHasNonResumableAuthority(
                    MountEntryRecords.toRecord(entry))) {
                return true;
            }
        }
        return false;
    }

    /** Returns the redacted form used for topology and equality checks. */    static Map<String, Object> redactMountCredentialsForPersistence(Entry entry) {
        Map<String, Object> record = MountEntryRecords.toRecord(entry);
        if (record.isEmpty()) {
            return record;
        }
        if (!"mount".equals(record.get("type"))) {
            // Typed mount topology lives in canonical top-level fields; dropping config keeps residual
            // provider authority out of persisted state.
            record.remove("config");
        }
        for (String field : MountCredentialFields.configuredFields(
            MountEntryRecords.toRecord(entry))) {
            MountCredentialFields.deleteNestedField(record, field);
        }
        return record;
    }

    /** Maps logical path to mount entry for every mount in the manifest. */
    static Map<String, Entry> mountsByLogicalPath(Manifest manifest) {
        Map<String, Entry> mounts = new LinkedHashMap<>();
        for (ManifestMountTarget target : manifest.mountTargets()) {
            if (MountEntryRecords.isMount(target.entry())) {
                mounts.put(target.logicalPath(), target.entry());
            }
        }
        return mounts;
    }

    static void assertMatchingMountTopology(Manifest persistedManifest, Manifest trustedManifest,
                                            Map<String, Entry> persisted, Map<String, Entry> trusted) {
        if (!java.util.Objects.equals(persistedManifest.root(), trustedManifest.root())) {
            throw new SandboxMountError(
                "Sandbox session state mount root does not match current trusted configuration.",
                null,
                SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
        Set<String> allPaths = new TreeSet<>(persisted.keySet());
        allPaths.addAll(trusted.keySet());
        List<String> topologyMismatch = new ArrayList<>();
        for (String path : allPaths) {
            if (!persisted.containsKey(path) || !trusted.containsKey(path)) {
                topologyMismatch.add(path);
            }
        }
        Collections.sort(topologyMismatch);
        if (!topologyMismatch.isEmpty()) {
            throw new SandboxMountError(
                "Sandbox session state mount topology does not match current trusted configuration for "
                    + "these entry paths: " + String.join(", ", topologyMismatch) + ".",
                null,
                SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
        List<String> configMismatch = new ArrayList<>();
        for (Map.Entry<String, Entry> entry : persisted.entrySet()) {
            if (!StableJson.stringify(redactMountCredentialsForPersistence(entry.getValue()))
                .equals(StableJson.stringify(
                    redactMountCredentialsForPersistence(trusted.get(entry.getKey()))))) {
                configMismatch.add(entry.getKey());
            }
        }
        Collections.sort(configMismatch);
        if (!configMismatch.isEmpty()) {
            throw new SandboxMountError(
                "Sandbox session state mount configuration does not match current trusted configuration "
                    + "for these entry paths: " + String.join(", ", configMismatch) + ".",
                null,
                SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
    }

    /**
     * Signature of the credential authority of {@code manifest}, resolved against the effective paths
     * recorded for {@code effectivePathSource}.
     */
    static String mountCredentialAuthoritySignature(Manifest manifest, Manifest effectivePathSource) {
        Map<String, String> effectivePaths = VALIDATED_EFFECTIVE_PATHS.get(effectivePathSource);
        List<ManifestMountTarget> targets = new ArrayList<>(manifest.mountTargets());
        targets.sort(java.util.Comparator.comparing(ManifestMountTarget::logicalPath));
        List<Map<String, Object>> items = new ArrayList<>();
        for (ManifestMountTarget target : targets) {
            Map<String, Object> record = MountEntryRecords.toRecord(target.entry());
            String effectivePath = effectivePaths != null
                ? effectivePaths.get(target.logicalPath())
                : null;
            if (effectivePath == null) {
                effectivePath = target.mountPath();
            }
            Map<String, Object> credentials = new LinkedHashMap<>();
            for (String field : MountCredentialFields.configuredFields(record)) {
                credentials.put(field, MountCredentialFields.readNestedField(record, field));
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("path", target.logicalPath());
            item.put("effectivePath", effectivePath);
            item.put("credentials", credentials);
            Map<String, Object> acknowledgement = new LinkedHashMap<>();
            acknowledgement.put("mount_scoped",
                manifest.acknowledgesInContainerMountCredentialExposure(effectivePath, "mount_scoped"));
            acknowledgement.put("broad",
                manifest.acknowledgesInContainerMountCredentialExposure(effectivePath, "broad"));
            item.put("inContainerExposureAcknowledgement", acknowledgement);
            items.add(item);
        }
        return StableJson.stringify(items);
    }

    /** Signature of the credential environment each mount resolves for {@code environment}. */
    static String mountCredentialEnvironmentAuthoritySignature(Manifest manifest,
                                                               Map<String, String> environment) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (ManifestMountTarget target : manifest.mountTargets()) {
            Map<String, String> resolved = MountCredentialFields.credentialEnvironmentForEntry(
                MountEntryRecords.toRecord(target.entry()), environment);
            if (resolved.isEmpty()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("mountPath", target.mountPath());
            item.put("environment", new LinkedHashMap<>(resolved));
            items.add(item);
        }
        items.sort(java.util.Comparator.comparing(
            item -> String.valueOf(item.get("mountPath"))));
        return StableJson.stringify(items);
    }

    static List<SandboxPathGrantInit> grantsAsInits(List<SandboxPathGrant> grants) {
        List<SandboxPathGrantInit> inits = new ArrayList<>();
        for (SandboxPathGrant grant : grants) {
            inits.add(new SandboxPathGrantInit(
                grant.path(),
                grant.hostPath() == null || grant.hostPath().isEmpty() ? null : grant.hostPath(),
                grant.readOnly(),
                grant.description() == null || grant.description().isEmpty()
                    ? null
                    : grant.description()));
        }
        return inits;
    }

    /** Shallow clone of the manifest: same entries, environment, and grants. */
    static Manifest cloneManifest(Manifest manifest) {
        Manifest clone = Manifest.builder()
            .version(manifest.version())
            .root(manifest.root())
            .entries(manifest.entries())
            .environment(manifest.environment())
            .users(manifest.users())
            .groups(manifest.groups())
            .extraPathGrants(grantsAsInits(manifest.extraPathGrants()))
            .remoteMountCommandAllowlist(manifest.remoteMountCommandAllowlist())
            .build();
        copyValidatedMountEffectivePaths(clone, manifest);
        return clone;
    }
}
