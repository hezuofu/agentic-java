package io.agenticbox.sandbox.mount;

import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.SandboxGroup;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import io.agenticbox.sandbox.shared.RemoteMountCommandAllowlist;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Manifest persistence and delta merging, mirroring {@code manifestPersistence.ts}.
 *
 * <p>Three concerns meet here. Environment serialisation must drop ephemeral values and value
 * references — persisting them would leak secrets into a snapshot and make resume depend on
 * regenerated data. Merging must be by key/path/name rather than wholesale replacement so a
 * partial update cannot drop siblings. And the redacted host-path grant bookkeeping records which
 * grants lost their native host path so a later rebind knows what to restore.</p>
 */
public final class ManifestPersistence {

    private ManifestPersistence() {}

    /** The pair the TypeScript helpers accept: a manifest plus the current runtime environment. */
    public record State(Manifest manifest, Map<String, String> environment) {
        public State {
            Objects.requireNonNull(manifest, "manifest");
            environment = environment == null ? Map.of() : Map.copyOf(environment);
        }

        public static State of(Manifest manifest) {
            return new State(manifest, Map.of());
        }
    }

    /**
     * Serialises the environment for persistence: non-ephemeral manifest values (overridden by the
     * live runtime value when one exists) followed by provider-added runtime keys.
     */
    public static Map<String, Environment> serializeEnvironmentForPersistence(State state) {
        Objects.requireNonNull(state, "state");
        Map<String, String> runtimeEnvironment = state.environment();
        Set<String> ephemeralKeys = new LinkedHashSet<>();
        Map<String, Environment> serialized = new LinkedHashMap<>();

        for (Map.Entry<String, Environment> entry : state.manifest().environment().entrySet()) {
            String key = entry.getKey();
            Environment value = entry.getValue();
            if (value.ephemeral() || value.hasResolver()) {
                ephemeralKeys.add(key);
                continue;
            }
            String runtimeValue = runtimeEnvironment.get(key);
            serialized.put(key, new Environment(
                    runtimeValue != null ? runtimeValue : value.value(),
                    null,
                    false,
                    value.description()));
        }

        for (Map.Entry<String, String> entry : runtimeEnvironment.entrySet()) {
            String key = entry.getKey();
            if (state.manifest().environment().containsKey(key) || ephemeralKeys.contains(key)) {
                continue;
            }
            // Provider startup may add runtime env vars that are not in the manifest; keep them
            // unless they collide with an explicitly ephemeral manifest key.
            serialized.put(key, new Environment(entry.getValue(), null, false, null));
        }
        return serialized;
    }

    /** {@link #serializeEnvironmentForPersistence(State)} reduced to plain values. */
    public static Map<String, String> sanitizeEnvironmentForPersistence(State state) {
        Map<String, String> sanitized = new LinkedHashMap<>();
        serializeEnvironmentForPersistence(state)
                .forEach((key, value) -> sanitized.put(key, value.value()));
        return sanitized;
    }

    /**
     * Merges {@code update} onto {@code base}. Entries are keyed by logical path, environment by
     * variable name, users and groups by name, path grants by path; only a custom remote-mount
     * command allowlist replaces the base one.
     */
    public static Manifest mergeManifestDelta(Manifest base, Manifest update) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(update, "update");

        Map<String, Entry> entries = new LinkedHashMap<>(base.entries());
        entries.putAll(update.entries());

        Map<String, Environment> environment = new LinkedHashMap<>(base.environment());
        environment.putAll(update.environment());

        List<SandboxPathGrant> grants = new ArrayList<>();
        Map<String, SandboxPathGrant> grantsByPath = new LinkedHashMap<>();
        for (SandboxPathGrant grant : base.extraPathGrants()) {
            grantsByPath.put(grant.path(), grant);
        }
        for (SandboxPathGrant grant : update.extraPathGrants()) {
            grantsByPath.put(grant.path(), grant);
        }
        grants.addAll(grantsByPath.values());

        List<String> allowlist = RemoteMountCommandAllowlist.hasCustom(update.remoteMountCommandAllowlist())
                ? update.remoteMountCommandAllowlist()
                : base.remoteMountCommandAllowlist();

        Manifest merged = Manifest.builder()
                .version(update.version())
                .root(base.root())
                .entries(entries)
                .environment(environment)
                .users(mergeNamedUsers(base.users(), update.users()))
                .groups(mergeNamedGroups(base.groups(), update.groups()))
                .extraPathGrants(toInits(grants))
                .remoteMountCommandAllowlist(allowlist)
                .build();

        merged.replaceInContainerMountCredentialExposurePolicy(
                unionExposurePolicy(base, update));
        return merged;
    }

    /** Merges a single entry into {@code base}, keeping every other entry untouched. */
    public static Manifest mergeManifestEntryDelta(Manifest base, String path, Entry entry) {
        Objects.requireNonNull(base, "base");
        Manifest delta = Manifest.builder()
                .root(base.root())
                .putEntry(path, entry)
                .build();
        return mergeManifestDelta(base, delta);
    }

    /**
     * Records which path grants no longer carry a native host path, so a resume knows what the
     * trusted manifest has to restore. Returns an empty map when nothing was redacted.
     */
    public static Map<String, Object> serializeHostPathGrantRedactionMetadata(
            Manifest manifest, Set<String> redactedPaths) {
        Objects.requireNonNull(manifest, "manifest");
        Set<String> paths = new LinkedHashSet<>(redactedPaths == null ? Set.of() : redactedPaths);
        for (SandboxPathGrant grant : manifest.extraPathGrants()) {
            if (grant.hasHostPath()) {
                paths.add(grant.path());
            }
        }
        if (paths.isEmpty()) {
            return Map.of();
        }
        return Map.of(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY, List.copyOf(paths));
    }

    /**
     * Reads the redacted-path list back out of persisted session state. Unknown shapes and
     * non-string entries are ignored rather than failing the resume.
     */
    public static List<String> deserializeHostPathGrantRedactionMetadata(Map<String, Object> state) {
        if (state == null) {
            return List.of();
        }
        Object value = state.get(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY);
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> paths = new ArrayList<>();
        for (Object entry : list) {
            if (entry instanceof String path) {
                paths.add(path);
            }
        }
        return List.copyOf(paths);
    }

    private static List<SandboxUser> mergeNamedUsers(List<SandboxUser> base, List<SandboxUser> update) {
        Map<String, SandboxUser> merged = new LinkedHashMap<>();
        for (SandboxUser user : base) {
            merged.put(user.name(), user);
        }
        for (SandboxUser user : update) {
            merged.put(user.name(), user);
        }
        return List.copyOf(merged.values());
    }

    private static List<SandboxGroup> mergeNamedGroups(List<SandboxGroup> base,
                                                       List<SandboxGroup> update) {
        Map<String, SandboxGroup> merged = new LinkedHashMap<>();
        for (SandboxGroup group : base) {
            merged.put(group.name(), group);
        }
        for (SandboxGroup group : update) {
            merged.put(group.name(), group);
        }
        return List.copyOf(merged.values());
    }

    private static List<SandboxPathGrantInit> toInits(List<SandboxPathGrant> grants) {
        List<SandboxPathGrantInit> inits = new ArrayList<>(grants.size());
        for (SandboxPathGrant grant : grants) {
            inits.add(SandboxPathGrantInit.from(grant));
        }
        return inits;
    }

    /** Union of both manifests' acknowledged exposure paths, per authority. */
    private static Map<String, Set<String>> unionExposurePolicy(Manifest base, Manifest update) {
        Map<String, Set<String>> union = new LinkedHashMap<>();
        for (Manifest source : List.of(base, update)) {
            source.inContainerMountCredentialExposurePolicy().forEach((authority, paths) ->
                    union.computeIfAbsent(authority, key -> new LinkedHashSet<>()).addAll(paths));
        }
        return union;
    }
}
