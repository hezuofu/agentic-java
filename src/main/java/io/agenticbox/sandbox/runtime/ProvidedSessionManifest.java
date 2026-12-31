package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestCopies;
import io.agenticbox.sandbox.manifest.ManifestEntries;
import io.agenticbox.sandbox.manifest.ManifestMountTarget;
import io.agenticbox.sandbox.manifest.SandboxGroup;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.ManifestPersistence;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.mount.SandboxStateAccess;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import io.agenticbox.sandbox.shared.RemoteMountCommandAllowlist;
import io.agenticbox.sandbox.shared.SandboxEnvironment;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Applying a manifest to an already-running, caller-provided sandbox session. Mirrors
 * {@code sandbox/runtime/providedSessionManifest.ts}.
 *
 * <p>A provided session may already have long-lived processes, mounts and provider state, so only
 * <b>additive file materialisation</b> is allowed: the root, the environment, users and groups, and
 * every existing entry are frozen, and new mounts cannot be introduced. Changes that would need a
 * different topology have to go through create/resume instead.</p>
 *
 * <p><b>Deliberate difference:</b> the reference mutates {@code session.state.manifest} directly
 * after the provider effects succeed. The JVM session state is an immutable envelope owned by the
 * provider, so the commit is returned to the caller, which writes it back through
 * {@link Host#commitManifest(Manifest)}. The merge order is unchanged, so a provider that commits a
 * destructive or stale manifest still cannot drop entries that existed before the call.</p>
 */
public final class ProvidedSessionManifest {

    private static final Map<Object, CompletableFuture<Void>> MUTATION_TAILS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    private ProvidedSessionManifest() {}

    /**
     * The provided session the manifest is applied to. {@code host} is the identity the exclusive
     * queue is keyed by; it is usually the session state object.
     */
    public interface Host {
        /** Provider-visible manifest of the live session. */
        Manifest currentManifest();

        /** Writes the committed manifest back into the provider-visible state. */
        void commitManifest(Manifest manifest);

        /** True when the provider can apply a manifest delta itself (TS {@code session.applyManifest}). */
        default boolean supportsApplyManifest() {
            return false;
        }

        /** Provider-side delta application, used only when {@link #supportsApplyManifest()} is true. */
        default void applyManifest(Manifest delta, String runAs) {
            throw new UnsupportedOperationException("This provided session cannot apply manifests.");
        }

        /** True when the provider can materialise a single entry (TS {@code session.materializeEntry}). */
        default boolean supportsMaterializeEntry() {
            return false;
        }

        /** Provider-side single-entry materialisation. */
        default void materializeEntry(String path, Entry entry, String runAs) {
            throw new UnsupportedOperationException("This provided session cannot materialize entries.");
        }
    }

    /**
     * Validates and applies {@code manifest} to a live provided session, returning the committed
     * manifest. Runs inside the per-session mutation queue so concurrent additive updates serialise.
     */
    public static CompletableFuture<Manifest> applyManifestToProvidedSession(
            Object host, Supplier<Manifest> apply) {
        return withExclusiveManifestMutation(host, apply);
    }

    /**
     * Full apply flow. {@code host} is both the queue key and the commit target; {@code state} is the
     * object whose unsafe marker gates the operation (a state marked unsafe is never touched).
     */
    public static CompletableFuture<Manifest> applyManifestToProvidedSession(
            Object state, Host host, Manifest target, String runAs) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(target, "manifest");
        return withExclusiveManifestMutation(host, () -> {
            SandboxStateAccess.assertUsable(state);
            Manifest current = host.currentManifest();
            Manifest currentSnapshot = ManifestCopies.cloneManifest(current);
            Map<String, Object> currentEnvironment = new LinkedHashMap<>(
                    SandboxEnvironment.materializeStaticEnvironment(current));
            MountSecurity.validateMountCredentialBoundaries(current);
            MountSecurity.validateMountEnvironmentCredentialBoundaries(current, currentEnvironment);

            validateUpdate(current, target);
            Manifest delta = delta(current, target);
            Manifest next = ManifestPersistence.mergeManifestDelta(current, delta);
            if (!current.mountTargets().isEmpty()) {
                Manifest nextTrusted = mergeProvidedMountAuthority(next, current, target);
                LiveMountAuthority.assertLiveMountCredentialAuthorityMatches(current, nextTrusted);
                Map<String, String> trustedEnvironment = nextTrusted.resolveEnvironment(Map.of());
                MountSecurity.validateMountEnvironmentCredentialBoundaries(
                        nextTrusted, new LinkedHashMap<>(trustedEnvironment));
                LiveMountAuthority.assertLiveMountEnvironmentAuthorityMatches(
                        current, nextTrusted, trustedEnvironment);
            }
            if (isEmpty(delta)) {
                return current;
            }
            Map<String, Object> nextEnvironment = new LinkedHashMap<>(
                    SandboxEnvironment.materializeStaticEnvironment(next));
            MountSecurity.validateMountCredentialBoundaries(next);
            MountSecurity.validateMountEnvironmentCredentialBoundaries(next, nextEnvironment);

            if (host.supportsApplyManifest()) {
                host.applyManifest(delta, runAs);
            } else if (!delta.entries().isEmpty()) {
                if (!host.supportsMaterializeEntry()) {
                    throw new UserError(
                            "Provided sandbox sessions must support applyManifest() or materializeEntry() "
                                    + "when the agent declares manifest entries.");
                }
                for (Map.Entry<String, Entry> entry : delta.entries().entrySet()) {
                    host.materializeEntry(entry.getKey(), entry.getValue(), runAs);
                }
            }

            // Merge through the provider-visible state as it is *now*, so entries that existed before
            // the callback cannot be dropped by a stale or destructive provider commit.
            Manifest committed = ManifestPersistence.mergeManifestDelta(
                    ManifestPersistence.mergeManifestDelta(currentSnapshot, host.currentManifest()),
                    delta);
            LiveMountAuthority.recordLiveMountCredentialAuthority(committed, host.currentManifest());
            host.commitManifest(committed);
            return committed;
        });
    }

    /** Mirrors {@code withExclusiveProvidedSessionManifestMutation}. Not reentrant, like the TS queue. */
    public static <T> CompletableFuture<T> withExclusiveManifestMutation(
            Object host, Supplier<T> operation) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(operation, "operation");
        CompletableFuture<Void> previous;
        CompletableFuture<Void> turn = new CompletableFuture<>();
        CompletableFuture<Void> tail;
        synchronized (MUTATION_TAILS) {
            previous = MUTATION_TAILS.getOrDefault(host, CompletableFuture.completedFuture(null));
            tail = previous.handle((ignored, failure) -> null).thenCombine(turn, (a, b) -> null);
            MUTATION_TAILS.put(host, tail);
        }
        CompletableFuture<T> result;
        try {
            result = previous.handle((ignored, failure) -> null)
                    .thenApply(ignored -> operation.get());
        } catch (RuntimeException failure) {
            turn.complete(null);
            synchronized (MUTATION_TAILS) {
                if (MUTATION_TAILS.get(host) == tail) {
                    MUTATION_TAILS.remove(host);
                }
            }
            throw failure;
        }
        return result.whenComplete((value, failure) -> {
            turn.complete(null);
            synchronized (MUTATION_TAILS) {
                if (MUTATION_TAILS.get(host) == tail) {
                    MUTATION_TAILS.remove(host);
                }
            }
        });
    }

    /** Returns the commit manifest, unwrapping {@link CompletionException} the way the caller expects. */
    public static Manifest await(CompletableFuture<Manifest> future) {
        try {
            return future.join();
        } catch (CompletionException failure) {
            Throwable cause = failure.getCause() != null ? failure.getCause() : failure;
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw failure;
        }
    }

    /**
     * Mirrors {@code validateProvidedSessionManifestUpdate}: a live session may only gain new file
     * entries (and add children to existing directories); everything else is frozen.
     */
    public static void validateUpdate(Manifest current, Manifest target) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(target, "target");
        if (!Objects.equals(current.root(), target.root())) {
            throw new UserError(
                    "Live sandbox sessions cannot change manifest.root. Create or resume a session with "
                            + "the desired root instead.");
        }
        validateNoEnvironmentDelta(current, target);
        if (!addedOrChangedUsers(current.users(), target.users()).isEmpty()) {
            throw new UserError(
                    "Live sandbox sessions cannot change manifest users. Create or resume a session with "
                            + "the desired users instead.");
        }
        if (!addedOrChangedGroups(current.groups(), target.groups()).isEmpty()) {
            throw new UserError(
                    "Live sandbox sessions cannot change manifest groups. Create or resume a session with "
                            + "the desired groups instead.");
        }
        validateEntryUpdates(current, target);
    }

    private static void validateNoEnvironmentDelta(Manifest current, Manifest target) {
        Map<String, Object> currentEnvironment = SandboxEnvironment.serializeManifestEnvironment(current);
        Map<String, Object> targetEnvironment = SandboxEnvironment.serializeManifestEnvironment(target);
        for (Map.Entry<String, Object> entry : targetEnvironment.entrySet()) {
            if (!jsonEqual(currentEnvironment.get(entry.getKey()), entry.getValue())) {
                throw new UserError(
                        "Live sandbox sessions cannot change manifest environment variables. Create or "
                                + "resume a session with the desired environment instead.");
            }
        }
    }

    private static void validateEntryUpdates(Manifest current, Manifest target) {
        boolean activeMountAuthorityMatches = LiveMountAuthority.liveMountCredentialAuthorityMatches(
                current, target);
        Map<String, Entry> currentEntriesByPath = entriesByPath(current);

        for (ManifestEntries.IterEntry iter : ManifestEntries.iterEntries(target)) {
            String logicalPath = iter.logicalPath();
            Entry entry = iter.entry();
            Entry existing = currentEntriesByPath.get(logicalPath);
            if (existing == null) {
                if (entry.isMount()) {
                    throw new UserError("Live sandbox sessions cannot add mount entries: "
                            + pathLabel(logicalPath));
                }
                continue;
            }
            if (!Objects.equals(existing.type(), entry.type())) {
                throw new UserError("Live sandbox sessions cannot replace manifest entry types: "
                        + pathLabel(logicalPath));
            }
            if (existing.isMount() || entry.isMount()) {
                if (!jsonEqual(existing, entry) && !activeMountAuthorityMatches) {
                    throw new UserError("Live sandbox sessions cannot change mount entries: "
                            + pathLabel(logicalPath));
                }
                continue;
            }
            if (existing.isDir() && entry.isDir()) {
                if (!jsonEqual(withoutDirChildren(existing), withoutDirChildren(entry))) {
                    throw new UserError("Live sandbox sessions cannot change manifest entries: "
                            + pathLabel(logicalPath));
                }
                continue;
            }
            if (!jsonEqual(existing, entry)) {
                throw new UserError("Live sandbox sessions cannot change manifest entries: "
                        + pathLabel(logicalPath));
            }
        }
    }

    private static Entry withoutDirChildren(Entry entry) {
        if (!(entry instanceof DirEntry dir)) {
            return entry;
        }
        return new DirEntry(dir.common(), Map.of());
    }

    /**
     * Mirrors {@code buildProvidedSessionManifestDelta}: only the paths the target adds are written,
     * and a default allowlist is never sent because that would overwrite a provider's customisation.
     */
    public static Manifest delta(Manifest current, Manifest target) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(target, "target");
        Map<String, Entry> currentEntriesByPath = entriesByPath(current);
        Set<String> existingPaths = new LinkedHashSet<>();
        for (String path : currentEntriesByPath.keySet()) {
            addPathAndParents(existingPaths, path);
        }

        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> entry : target.entries().entrySet()) {
            visitTargetEntry(entries, currentEntriesByPath, existingPaths,
                    ManifestEntries.normalize(entry.getKey()), entry.getValue());
        }

        List<SandboxUser> users = addedOrChangedUsers(current.users(), target.users());
        List<SandboxGroup> groups = addedOrChangedGroups(current.groups(), target.groups());
        List<SandboxPathGrantInit> grants = addedOrChangedPathGrants(
                current.extraPathGrants(), target.extraPathGrants());
        boolean allowlistDelta = RemoteMountCommandAllowlist.hasCustom(target.remoteMountCommandAllowlist())
                && !Objects.equals(current.remoteMountCommandAllowlist(),
                        target.remoteMountCommandAllowlist());

        Manifest.Builder builder = Manifest.builder()
                .root(current.root())
                .entries(entries)
                .users(users)
                .groups(groups)
                .extraPathGrants(grants);
        if (allowlistDelta) {
            builder.remoteMountCommandAllowlist(target.remoteMountCommandAllowlist());
        }
        return builder.build();
    }

    private static void visitTargetEntry(
            Map<String, Entry> entries,
            Map<String, Entry> currentEntriesByPath,
            Set<String> existingPaths,
            String logicalPath,
            Entry entry) {
        if (!existingPaths.contains(logicalPath)) {
            entries.put(logicalPath, entry);
            return;
        }
        // Existing directories are containers for additive children; their own metadata was already
        // checked by validateEntryUpdates().
        if (!entry.isDir() || !(entry instanceof DirEntry dir) || dir.children().isEmpty()) {
            return;
        }
        Entry currentEntry = currentEntriesByPath.get(logicalPath);
        if (currentEntry != null && !currentEntry.isDir()) {
            return;
        }
        for (Map.Entry<String, Entry> child : dir.children().entrySet()) {
            String normalizedChildPath = ManifestEntries.normalize(child.getKey());
            String childLogicalPath = logicalPath.isEmpty()
                    ? normalizedChildPath
                    : logicalPath + "/" + normalizedChildPath;
            visitTargetEntry(entries, currentEntriesByPath, existingPaths, childLogicalPath,
                    child.getValue());
        }
    }

    private static void addPathAndParents(Set<String> paths, String logicalPath) {
        if (logicalPath == null || logicalPath.isEmpty()) {
            return;
        }
        String[] segments = logicalPath.split("/");
        StringBuilder joined = new StringBuilder();
        for (int index = 0; index < segments.length; index++) {
            if (index > 0) {
                joined.append('/');
            }
            joined.append(segments[index]);
            paths.add(joined.toString());
        }
    }

    /** Mirrors {@code isManifestDeltaEmpty}. */
    public static boolean isEmpty(Manifest delta) {
        return delta.entries().isEmpty()
                && delta.environment().isEmpty()
                && delta.users().isEmpty()
                && delta.groups().isEmpty()
                && delta.extraPathGrants().isEmpty()
                && !RemoteMountCommandAllowlist.hasCustom(delta.remoteMountCommandAllowlist());
    }

    /**
     * Mirrors {@code mergeProvidedMountAuthority}: the caller's mount entries only keep authority over
     * mounts the live session already had; the exposure policy is the union of both manifests.
     */
    public static Manifest mergeProvidedMountAuthority(
            Manifest next, Manifest current, Manifest target) {
        Set<String> currentMountPaths = new LinkedHashSet<>();
        for (ManifestMountTarget mount : current.mountTargets()) {
            currentMountPaths.add(mount.logicalPath());
        }
        Manifest trusted = next;
        for (ManifestEntries.IterEntry iter : ManifestEntries.iterEntries(target)) {
            if (iter.entry().isMount() && currentMountPaths.contains(iter.logicalPath())) {
                trusted = ManifestPersistence.mergeManifestEntryDelta(
                        trusted, iter.logicalPath(), iter.entry());
            }
        }
        return trusted.copyInContainerMountCredentialExposurePolicy(List.of(next, target));
    }

    private static String pathLabel(String logicalPath) {
        return logicalPath == null || logicalPath.isEmpty() ? "." : logicalPath;
    }

    private static Map<String, Entry> entriesByPath(Manifest manifest) {
        Map<String, Entry> byPath = new LinkedHashMap<>();
        for (ManifestEntries.IterEntry iter : ManifestEntries.iterEntries(manifest)) {
            byPath.put(iter.logicalPath(), iter.entry());
        }
        return byPath;
    }

    private static boolean jsonEqual(Object left, Object right) {
        return Objects.equals(left, right);
    }

    /** Mirrors {@code addedOrChangedNamedObjects} for manifests' user lists. */
    public static List<SandboxUser> addedOrChangedUsers(
            List<SandboxUser> current, List<SandboxUser> target) {
        List<SandboxUser> out = new ArrayList<>();
        for (SandboxUser candidate : target == null ? List.<SandboxUser>of() : target) {
            SandboxUser existing = findUser(current, candidate.name());
            if (existing == null || !existing.equals(candidate)) {
                out.add(candidate);
            }
        }
        return out;
    }

    /** Mirrors {@code addedOrChangedNamedObjects} for manifests' group lists. */
    public static List<SandboxGroup> addedOrChangedGroups(
            List<SandboxGroup> current, List<SandboxGroup> target) {
        List<SandboxGroup> out = new ArrayList<>();
        for (SandboxGroup candidate : target == null ? List.<SandboxGroup>of() : target) {
            SandboxGroup existing = null;
            for (SandboxGroup item : current == null ? List.<SandboxGroup>of() : current) {
                if (Objects.equals(item.name(), candidate.name())) {
                    existing = item;
                    break;
                }
            }
            if (existing == null || !existing.equals(candidate)) {
                out.add(candidate);
            }
        }
        return out;
    }

    /** Mirrors {@code addedOrChangedPathKeyedObjects} for {@code extraPathGrants}. */
    public static List<SandboxPathGrantInit> addedOrChangedPathGrants(
            List<SandboxPathGrant> current, List<SandboxPathGrant> target) {
        Map<String, SandboxPathGrant> byPath = new LinkedHashMap<>();
        for (SandboxPathGrant grant : current == null ? List.<SandboxPathGrant>of() : current) {
            byPath.put(grant.path(), grant);
        }
        List<SandboxPathGrantInit> out = new ArrayList<>();
        for (SandboxPathGrant grant : target == null ? List.<SandboxPathGrant>of() : target) {
            SandboxPathGrant existing = byPath.get(grant.path());
            if (existing == null || !existing.equals(grant)) {
                out.add(SandboxPathGrantInit.from(grant));
            }
        }
        return out;
    }

    private static SandboxUser findUser(List<SandboxUser> users, String name) {
        for (SandboxUser user : users == null ? List.<SandboxUser>of() : users) {
            if (Objects.equals(user.name(), name)) {
                return user;
            }
        }
        return null;
    }

    /** Releases the queue entry for {@code host} (the TS WeakMap would have collected it). */
    public static void forget(Object host) {
        MUTATION_TAILS.remove(host);
    }

    /** Clears the queue map between tests. */
    public static void resetForTests() {
        synchronized (MUTATION_TAILS) {
            MUTATION_TAILS.clear();
        }
    }
}
