package io.agenticbox.sandbox.manifest;

import static io.agenticbox.sandbox.path.PosixPath.hasBackslashPathSeparator;
import static io.agenticbox.sandbox.path.PosixPath.hasParentPathSegment;
import static io.agenticbox.sandbox.path.PosixPath.normalizePosixPath;
import static io.agenticbox.sandbox.path.PosixPath.relativePosixPathWithinRoot;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.TypedMount;
import io.agenticbox.sandbox.pathgrants.PathGrants;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import io.agenticbox.sandbox.shared.RemoteMountCommandAllowlist;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A sandbox manifest: workspace root, entries, environment, users/groups, and
 * explicit path grants. Mirrors {@code Manifest} in manifest.ts with a focused
 * subset (path normalization, mount target resolution, and in-container
 * credential-exposure acknowledgements) sufficient for mount validation.
 */
public final class Manifest {
    private static final int DEFAULT_VERSION = 1;
    private static final String DEFAULT_ROOT = "/workspace";

    private final int version;
    private final String root;
    private final Map<String, Entry> entries;
    private final Map<String, Environment> environment;
    private final List<SandboxUser> users;
    private final List<SandboxGroup> groups;
    private final List<SandboxPathGrant> extraPathGrants;
    private final List<String> remoteMountCommandAllowlist;

    private final Set<String> mountScopedAcknowledgedPaths = new HashSet<>();
    private final Set<String> broadCredentialAcknowledgedPaths = new HashSet<>();

    private Manifest(int version, String root, Map<String, Entry> entries, Map<String, Environment> environment,
                     List<SandboxUser> users, List<SandboxGroup> groups,
                     List<SandboxPathGrant> extraPathGrants, List<String> remoteMountCommandAllowlist) {
        this.version = version;
        this.root = root;
        this.entries = entries;
        this.environment = environment;
        this.users = users;
        this.groups = groups;
        this.extraPathGrants = extraPathGrants;
        this.remoteMountCommandAllowlist = remoteMountCommandAllowlist;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static Manifest create() {
        // The reference's `new Manifest()` carries the stock remote-mount command allowlist, not an
        // empty one; an empty list means "no command may touch a remote mount".
        return new Manifest(DEFAULT_VERSION, DEFAULT_ROOT, Map.of(), Map.of(), List.of(), List.of(),
                List.of(), RemoteMountCommandAllowlist.DEFAULT);
    }

    /**
     * Starts a builder that carries every field of this manifest, including the
     * in-container mount credential exposure policy. Lets callers derive a modified
     * manifest without rebuilding it field by field.
     */
    public Builder toBuilder() {
        Builder builder = new Builder()
                .version(version)
                .root(root)
                .entries(new LinkedHashMap<>(entries))
                .environment(new LinkedHashMap<>(environment))
                .users(users)
                .groups(groups)
                .remoteMountCommandAllowlist(remoteMountCommandAllowlist)
                .mountCredentialExposurePolicy(inContainerMountCredentialExposurePolicy());
        List<SandboxPathGrantInit> grants = new ArrayList<>();
        for (SandboxPathGrant grant : extraPathGrants) {
            grants.add(SandboxPathGrantInit.from(grant));
        }
        return builder.extraPathGrants(grants);
    }

    public int version() {
        return version;
    }

    public String root() {
        return root;
    }

    public Map<String, Entry> entries() {
        return entries;
    }

    public Map<String, Environment> environment() {
        return environment;
    }

    public List<SandboxUser> users() {
        return users;
    }

    public List<SandboxGroup> groups() {
        return groups;
    }

    public List<SandboxPathGrant> extraPathGrants() {
        return extraPathGrants;
    }

    public List<String> remoteMountCommandAllowlist() {
        return remoteMountCommandAllowlist;
    }

    /**
     * Whether this manifest carries nothing but defaults: default version and root, no entries,
     * environment, users, groups or extra path grants, and the stock remote-mount command allowlist.
     * Mirrors {@code isDefaultManifest} in {@code runtime/manager.ts}.
     *
     * <p>The check exists because handing a truly default manifest to a client's {@code create} can
     * override that provider's natural root defaults, so the manager passes {@code null} instead.</p>
     */
    public boolean isDefault() {
        return version == DEFAULT_VERSION
            && DEFAULT_ROOT.equals(root)
            && entries.isEmpty()
            && environment.isEmpty()
            && users.isEmpty()
            && groups.isEmpty()
            && extraPathGrants.isEmpty()
            && RemoteMountCommandAllowlist.isDefault(remoteMountCommandAllowlist);
    }

    /**
     * Returns mount targets most-specific-first for path resolution.
     */
    public List<ManifestMountTarget> mountTargets() {
        List<ManifestMountTarget> targets = new ArrayList<>();
        collectMountTargets(entries, "", 0, targets);
        targets.sort(Comparator.comparingInt((ManifestMountTarget t) -> t.mountPath().length()).reversed());
        return targets;
    }

    /**
     * Returns mount targets parent-first for filesystem materializers.
     */
    public List<ManifestMountTarget> mountTargetsForMaterialization() {
        List<ManifestMountTarget> targets = new ArrayList<>();
        collectMountTargets(entries, "", 0, targets);
        targets.sort(Comparator.comparingInt((ManifestMountTarget t) -> t.mountPath().length()));
        return targets;
    }

    /**
     * Returns the in-container mount credential exposure policy as
     * {@code authority -> acknowledged path keys}, mirroring the TS side table that rides with the
     * manifest. Empty sets are omitted.
     */
    public Map<String, Set<String>> inContainerMountCredentialExposurePolicy() {
        Map<String, Set<String>> policy = new LinkedHashMap<>();
        if (!mountScopedAcknowledgedPaths.isEmpty()) {
            policy.put("mount_scoped", new LinkedHashSet<>(mountScopedAcknowledgedPaths));
        }
        if (!broadCredentialAcknowledgedPaths.isEmpty()) {
            policy.put("broad", new LinkedHashSet<>(broadCredentialAcknowledgedPaths));
        }
        return policy;
    }

    /**
     * Replaces the exposure policy wholesale. An empty policy removes it, matching
     * {@code replaceManifestMountCredentialExposurePolicy} deleting the side table for target.
     */
    public Manifest replaceInContainerMountCredentialExposurePolicy(
            Map<String, Set<String>> policy) {
        mountScopedAcknowledgedPaths.clear();
        broadCredentialAcknowledgedPaths.clear();
        if (policy == null) {
            return this;
        }
        for (String authority : List.of("mount_scoped", "broad")) {
            Set<String> paths = policy.get(authority);
            if (paths == null || paths.isEmpty()) {
                continue;
            }
            Set<String> target = "broad".equals(authority)
                    ? broadCredentialAcknowledgedPaths
                    : mountScopedAcknowledgedPaths;
            target.addAll(paths);
        }
        return this;
    }

    /**
     * Unions the exposure policies of {@code sources} onto this manifest, mirroring
     * {@code copyManifestMountCredentialExposurePolicy(target, ...sources)}. With an empty
     * union the manifest's policy is left untouched (TS likewise skips the write).
     */
    public Manifest copyInContainerMountCredentialExposurePolicy(List<Manifest> sources) {
        Map<String, Set<String>> union = new LinkedHashMap<>();
        for (Manifest source : sources == null ? List.<Manifest>of() : sources) {
            if (source == null) {
                continue;
            }
            for (Map.Entry<String, Set<String>> entry
                    : source.inContainerMountCredentialExposurePolicy().entrySet()) {
                union.computeIfAbsent(entry.getKey(), key -> new LinkedHashSet<>())
                        .addAll(entry.getValue());
            }
        }
        if (union.isEmpty()) {
            return this;
        }
        return replaceInContainerMountCredentialExposurePolicy(union);
    }

    /** Acknowledges mount-scoped credential exposure for an exact mount path. */
    public Manifest withInContainerMountCredentialExposureAcknowledged(String mountPath) {
        acknowledge(mountScopedAcknowledgedPaths, mountPath);
        return this;
    }

    /** Acknowledges broad credential exposure for an exact mount path. */
    public Manifest withInContainerMountBroadCredentialExposureAcknowledged(String mountPath) {
        acknowledge(broadCredentialAcknowledgedPaths, mountPath);
        return this;
    }

    private void acknowledge(Set<String> acknowledged, String mountPath) {
        String normalized = normalizeAcknowledgedPath(mountPath);
        acknowledged.add("absolute:" + normalized);
        String relative = relativePosixPathWithinRoot(root, normalized);
        if (relative != null) {
            acknowledged.add("relative:" + relative);
        }
    }

    public boolean acknowledgesInContainerMountCredentialExposure(String mountPath, String authority) {
        String normalized = normalizeAcknowledgedPath(mountPath);
        String relative = relativePosixPathWithinRoot(root, normalized);
        Set<String> acknowledged = "broad".equals(authority)
                ? broadCredentialAcknowledgedPaths
                : mountScopedAcknowledgedPaths;
        return acknowledged.contains("absolute:" + normalized)
                || (relative != null && acknowledged.contains("relative:" + relative));
    }

    public Map<String, String> resolveEnvironment(Map<String, String> overrides) {
        Map<String, String> resolved = new LinkedHashMap<>();
        for (Map.Entry<String, Environment> entry : environment.entrySet()) {
            resolved.put(entry.getKey(), entry.getValue().resolve());
        }
        if (overrides != null) {
            resolved.putAll(overrides);
        }
        return resolved;
    }

    /**
     * Returns workspace-relative paths that must be excluded from snapshots:
     * ephemeral entries plus ephemeral mount effective paths. Mirrors
     * {@code ephemeralPersistencePaths}.
     */
    public java.util.Set<String> ephemeralPersistencePaths() {
        java.util.Set<String> paths = new java.util.HashSet<>();
        collectEphemeralPaths(entries, "", paths);
        for (ManifestMountTarget target : mountTargets()) {
            if (target.entry().ephemeral()) {
                String relative = relativePosixPathWithinRoot(root, target.mountPath());
                if (relative != null) {
                    paths.add(relative);
                }
            }
        }
        return paths;
    }

    private static void collectEphemeralPaths(Map<String, Entry> entries, String prefix,
                                              java.util.Set<String> out) {
        for (Map.Entry<String, Entry> entry : entries.entrySet()) {
            String logicalPath = prefix.isEmpty() ? entry.getKey() : prefix + "/" + entry.getKey();
            Entry value = entry.getValue();
            if (value.ephemeral()) {
                out.add(logicalPath);
            }
            if (value instanceof DirEntry dir) {
                collectEphemeralPaths(dir.children(), logicalPath, out);
            }
        }
    }

    private static void collectMountTargets(Map<String, Entry> entries, String prefix, int depth,
                                            List<ManifestMountTarget> out) {
        for (Map.Entry<String, Entry> entry : entries.entrySet()) {
            String logicalPath = prefix.isEmpty() ? entry.getKey() : prefix + "/" + entry.getKey();
            Entry value = entry.getValue();
            if (value instanceof io.agenticbox.sandbox.entries.MountEntry mount) {
                String absolutePath = joinRoot(prefix, entry.getKey());
                String mountPath = mount.mountPath() != null && !mount.mountPath().isBlank()
                        ? normalizePosixPath(mount.mountPath())
                        : absolutePath;
                out.add(new ManifestMountTarget(logicalPath, absolutePath, mount, mountPath, depth));
            } else if (value instanceof TypedMount typedMount) {
                String absolutePath = joinRoot(prefix, entry.getKey());
                String mountPath = typedMount.mountPath() != null && !typedMount.mountPath().isBlank()
                        ? normalizePosixPath(typedMount.mountPath())
                        : absolutePath;
                out.add(new ManifestMountTarget(logicalPath, absolutePath, typedMount, mountPath, depth));
            } else if (value instanceof DirEntry dir) {
                collectMountTargets(dir.children(), logicalPath, depth + 1, out);
            }
        }
    }

    private static String joinRoot(String prefix, String name) {
        // Absolute manifest-relative path used for mount-target path resolution.
        if (prefix.isEmpty()) {
            return "/" + name;
        }
        return "/" + prefix + "/" + name;
    }

    private static String normalizeAcknowledgedPath(String mountPath) {
        return normalizePosixPath(mountPath);
    }

    public static final class Builder {
        private int version = DEFAULT_VERSION;
        private String root = DEFAULT_ROOT;
        private Map<String, Entry> entries = new HashMap<>();
        private Map<String, Environment> environment = new LinkedHashMap<>();
        private List<SandboxUser> users = new ArrayList<>();
        private List<SandboxGroup> groups = new ArrayList<>();
        private List<SandboxPathGrantInit> extraPathGrants = new ArrayList<>();
        private List<String> remoteMountCommandAllowlist =
                new ArrayList<>(RemoteMountCommandAllowlist.DEFAULT);
        private Map<String, Set<String>> mountCredentialExposurePolicy = new LinkedHashMap<>();

        public Builder version(int version) {
            this.version = version;
            return this;
        }

        public Builder root(String root) {
            this.root = root;
            return this;
        }

        public Builder entries(Map<String, Entry> entries) {
            this.entries = new HashMap<>(entries);
            return this;
        }

        public Builder putEntry(String logicalPath, Entry entry) {
            this.entries.put(logicalPath, entry);
            return this;
        }

        public Builder environment(Map<String, Environment> environment) {
            this.environment = new LinkedHashMap<>(environment);
            return this;
        }

        public Builder putEnvironment(String name, Environment value) {
            this.environment.put(name, value);
            return this;
        }

        public Builder putEnvironment(String name, String value) {
            this.environment.put(name, Environment.of(value));
            return this;
        }

        public Builder putResolvedEnvironment(String name, Supplier<String> resolver) {
            this.environment.put(name, Environment.resolved(resolver));
            return this;
        }

        public Builder users(List<SandboxUser> users) {
            this.users = new ArrayList<>(users);
            return this;
        }

        public Builder groups(List<SandboxGroup> groups) {
            this.groups = new ArrayList<>(groups);
            return this;
        }

        public Builder extraPathGrants(List<SandboxPathGrantInit> extraPathGrants) {
            this.extraPathGrants = new ArrayList<>(extraPathGrants);
            return this;
        }

        public Builder remoteMountCommandAllowlist(List<String> allowlist) {
            this.remoteMountCommandAllowlist = new ArrayList<>(allowlist);
            return this;
        }

        /**
         * Sets the in-container mount credential exposure policy the built manifest starts
         * with. Mirrors {@code replaceManifestMountCredentialExposurePolicy}.
         */
        public Builder mountCredentialExposurePolicy(Map<String, Set<String>> policy) {
            this.mountCredentialExposurePolicy = policy == null
                    ? new LinkedHashMap<>()
                    : new LinkedHashMap<>(policy);
            return this;
        }

        public Manifest build() {
            if (hasBackslashPathSeparator(root)) {
                throw new IllegalArgumentException("Sandbox workspace root must use POSIX path separators.");
            }
            if (hasParentPathSegment(root)) {
                throw new IllegalArgumentException("Sandbox workspace root must not contain parent segments.");
            }
            String normalizedRoot = normalizePosixPath(root);
            if (!normalizedRoot.startsWith("/")) {
                throw new IllegalArgumentException("Sandbox workspace root must be POSIX absolute.");
            }
            Map<String, Entry> normalizedEntries = new LinkedHashMap<>();
            for (Map.Entry<String, Entry> entry : entries.entrySet()) {
                normalizedEntries.put(normalizeLogicalPath(entry.getKey()), entry.getValue());
            }
            List<SandboxPathGrant> grants = new ArrayList<>();
            for (SandboxPathGrantInit init : extraPathGrants) {
                grants.add(PathGrants.normalize(init));
            }
            grants.sort(Comparator.comparingInt((SandboxPathGrant g) -> g.path().length()).reversed());

            Manifest manifest = new Manifest(
                    version,
                    normalizedRoot,
                    Map.copyOf(normalizedEntries),
                    Map.copyOf(environment),
                    List.copyOf(users),
                    List.copyOf(groups),
                    List.copyOf(grants),
                    List.copyOf(remoteMountCommandAllowlist));
            if (!mountCredentialExposurePolicy.isEmpty()) {
                manifest.replaceInContainerMountCredentialExposurePolicy(mountCredentialExposurePolicy);
            }
            return manifest;
        }

        private static String normalizeLogicalPath(String logicalPath) {
            if (hasBackslashPathSeparator(logicalPath)) {
                throw new IllegalArgumentException("Manifest entry path must use POSIX separators: " + logicalPath);
            }
            if (logicalPath.startsWith("/")) {
                throw new IllegalArgumentException("Manifest entry path must be workspace-relative: " + logicalPath);
            }
            if (hasParentPathSegment(logicalPath)) {
                throw new IllegalArgumentException("Manifest entry path must not contain parent segments: " + logicalPath);
            }
            return normalizePosixPath(logicalPath);
        }
    }
}
