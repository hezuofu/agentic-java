package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.error.SandboxLifecycleError;
import io.agenticbox.sandbox.error.SandboxWorkspaceRootNotFoundError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.mount.PathGrantRebind;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Lifecycle core of the sandbox runtime manager. Mirrors the session-registry part of
 * {@code SandboxRuntimeManager} in {@code runtime/manager.ts}:
 *
 * <ul>
 *   <li>one live session per agent key, re-used across turns;</li>
 *   <li>ownership tracking so only sessions this manager created get closed;</li>
 *   <li>agent key allocation ({@code name}, then {@code name_2}, {@code name_3}, …).</li>
 * </ul>
 *
 * <p><b>Deliberately not implemented yet</b>: {@code prepareAgent} (agent capability cloning),
 * resume/adoption of preserved owned sessions, cleanup planning with snapshot preservation, and
 * {@code serializeState} — the JVM session SPI does not expose the provider state envelope the TS
 * manager serializes, so state persistence stays on {@link SerializedSandboxState} until a state
 * bridge exists. Callers must not assume resume semantics.
 */
public final class SandboxRuntimeManager {

    private final SandboxClient client;
    private final Map<String, SandboxSession> sessionsByAgentKey = new LinkedHashMap<>();
    private final Map<String, String> sessionAgentNamesByKey = new LinkedHashMap<>();
    private final Set<String> ownedSessionAgentKeys = new LinkedHashSet<>();
    /** Manifest each live session was created (or last validated) with, for mount-topology guards. */
    private final Map<String, Manifest> manifestsByAgentKey = new LinkedHashMap<>();
    private final Set<String> allocatedKeys = new TreeSet<>();
    private String currentAgentKey;

    public SandboxRuntimeManager(SandboxClient client) {
        if (client == null) {
            throw new IllegalArgumentException("sandbox runtime manager requires a client");
        }
        this.client = client;
    }

    public String backendId() {
        return client.backendId();
    }

    public Optional<String> currentAgentKey() {
        return Optional.ofNullable(currentAgentKey);
    }

    public Optional<SandboxSession> session(String agentKey) {
        return Optional.ofNullable(sessionsByAgentKey.get(agentKey));
    }

    public Set<String> agentKeys() {
        return Set.copyOf(allocatedKeys);
    }

    public boolean ownsSession(String agentKey) {
        return ownedSessionAgentKeys.contains(agentKey);
    }

    /**
     * Allocates a stable agent key for an agent name, suffixing duplicates the same way the TS
     * runtime does.
     */
    public String allocateAgentKey(String agentName) {
        String name = agentName == null || agentName.isBlank() ? "agent" : agentName;
        if (!allocatedKeys.contains(name)) {
            allocatedKeys.add(name);
            return name;
        }
        int suffix = 2;
        while (allocatedKeys.contains(name + "_" + suffix)) {
            suffix++;
        }
        String key = name + "_" + suffix;
        allocatedKeys.add(key);
        return key;
    }

    /**
     * Returns the live session for the agent key, creating one through the client when absent.
     * A creation failure leaves no session registered, so a later call retries cleanly instead of
     * reusing a half-started session.
     */
    public SandboxSession ensureSession(String agentKey, String agentName, Manifest manifest) {
        if (agentKey == null || agentKey.isBlank()) {
            throw new UserError("sandbox session requires an agent key.", null);
        }
        allocatedKeys.add(agentKey);

        SandboxSession existing = sessionsByAgentKey.get(agentKey);
        if (existing != null) {
            currentAgentKey = agentKey;
            Manifest boundManifest = manifestsByAgentKey.get(agentKey);
            if (boundManifest != null && manifest != null) {
                // A live session keeps the mounts it was created with; a later manifest may add mounts
                // but never drop or replace an existing one.
                LiveMountAuthority.assertExistingMountTopologyPreserved(boundManifest, manifest);
                manifestsByAgentKey.put(agentKey, manifest);
            }
            if (manifest != null) {
                LiveMountAuthority.captureLiveMountCredentialAuthorityIfAbsent(manifest, null);
            }
            return existing;
        }

        SandboxSession created;
        try {
            // A null manifest is valid: the client decides whether it needs one to create the session.
            created = client.create(SandboxClientCreateArgs.of(manifest));
        } catch (RuntimeException error) {
            // Nothing was registered, so there is nothing to close; surface the original failure.
            throw error;
        }
        if (created == null) {
            throw new UserError("sandbox client returned no session.", null);
        }
        registerSession(agentKey, agentName, created, true);
        if (manifest != null) {
            manifestsByAgentKey.put(agentKey, manifest);
            // The manager never resolves the credential environment itself; the client does. Capturing
            // the manifest as the credential authority keeps later resumes comparable.
            LiveMountAuthority.captureLiveMountCredentialAuthorityIfAbsent(manifest, null);
        }
        return created;
    }

    /** Registers an externally created session (for example a provided live session). */
    public void adoptSession(String agentKey, String agentName, SandboxSession session, boolean owned) {
        if (session == null) {
            throw new IllegalArgumentException("session must not be null");
        }
        registerSession(agentKey, agentName, session, owned);
    }

    /**
     * Reattaches to a persisted session. Refuses when the client cannot resume, or when the persisted
     * state carries the non-resumable authority marker — in that case the only safe action is a fresh
     * session, and the error says so instead of silently creating one.
     */
    public SandboxSession resumeSession(
        String agentKey, String agentName, SandboxSessionStateEnvelope state, Manifest trustedManifest
    ) {
        return resumeSession(agentKey, agentName, state, trustedManifest, trustedManifest);
    }

    /**
     * Reattaches to a persisted session, refusing when {@code requestedManifest} drifted from the
     * manifest the session was created with. The verified trusted manifest is what reaches the client,
     * so a caller cannot widen scope through resume.
     */
    public SandboxSession resumeSession(
        String agentKey,
        String agentName,
        SandboxSessionStateEnvelope state,
        Manifest requestedManifest,
        Manifest trustedManifest
    ) {
        if (agentKey == null || agentKey.isBlank()) {
            throw new UserError("sandbox session resume requires an agent key.", null);
        }
        if (state == null) {
            throw new UserError("sandbox session resume requires persisted state.", null);
        }
        if (!(client instanceof SandboxResumeClient resumeClient)) {
            throw new UserError(
                "sandbox client \"" + client.backendId() + "\" does not support resuming sessions.",
                null
            );
        }
        Object marker = state.providerState()
            .get(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY);
        if (Boolean.TRUE.equals(marker)) {
            throw new UserError(
                "persisted sandbox session cannot be resumed because its mount authority is not "
                    + "restorable; create a fresh session instead.",
                null
            );
        }
        Manifest resumeTrusted = ResumeManifestVerifier.resolveTrustedManifestForResume(
            requestedManifest == null ? trustedManifest : requestedManifest,
            trustedManifest
        );
        Manifest manifest = resumeTrusted;
        // The envelope keeps the manifest as a record. Rebuilding it gives the persisted topology, whose
        // credentials were stripped before persistence: rebind them from the trusted manifest so the
        // resumed session runs with current credentials instead of none.
        if (!state.manifest().isEmpty()) {
            Manifest persistedManifest = ManifestRecords.deserialize(state.manifest());
            // Which paths were redacted is not recoverable from an already-stripped record, so the
            // runtime keeps it beside the state (TS keeps it on the state object itself).
            Manifest reboundManifest = LiveMountAuthority.rebindPersistedMountCredentials(
                persistedManifest, resumeTrusted,
                new LinkedHashSet<>(MountCredentialSanitizer.readCredentialPaths(state.providerState())));
            LiveMountAuthority.recordPendingMountCredentialPaths(reboundManifest,
                MountCredentialSanitizer.readCredentialPaths(state.providerState()));
            manifest = reboundManifest;
        }
        // Native host paths are runtime authority: they come back only from the trusted manifest, and a
        // grant that stays without one is refused rather than silently downgraded to an in-container
        // grant the sandbox cannot read.
        PathGrantRebind.Result grantsRebound = PathGrantRebind.rebind(
            manifest, resumeTrusted, false, false,
            new LinkedHashSet<>(readStringList(
                state.providerState().get(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY))));
        PathGrantRebind.assertHostPathGrantsRebound(
            new LinkedHashSet<>(grantsRebound.unresolvedHostPathPaths()));
        manifest = grantsRebound.manifest();

        SandboxSession live = sessionsByAgentKey.get(agentKey);
        if (live != null) {
            Manifest boundManifest = manifestsByAgentKey.get(agentKey);
            if (boundManifest != null && manifest != null) {
                LiveMountAuthority.assertExistingMountTopologyPreserved(boundManifest, manifest);
            }
            LiveMountAuthority.captureLiveMountCredentialAuthorityIfAbsent(manifest, null);
            currentAgentKey = agentKey;
            return live;
        }

        SandboxSession resumed = resumeClient.resume(
            new SandboxResumeClient.ResumeArgs(state, manifest)
        );
        if (resumed == null) {
            throw new UserError("sandbox client returned no session on resume.", null);
        }
        registerSession(agentKey, agentName, resumed, true);
        if (manifest != null) {
            manifestsByAgentKey.put(agentKey, manifest);
            LiveMountAuthority.captureLiveMountCredentialAuthorityIfAbsent(manifest, null);
        }
        return resumed;
    }

    private void registerSession(
        String agentKey, String agentName, SandboxSession session, boolean owned
    ) {
        currentAgentKey = agentKey;
        sessionsByAgentKey.put(agentKey, session);
        sessionAgentNamesByKey.put(agentKey, agentName == null ? "" : agentName);
        if (owned) {
            ownedSessionAgentKeys.add(agentKey);
        } else {
            ownedSessionAgentKeys.remove(agentKey);
        }
    }

    /**
     * Closes every session this manager owns and forgets the registry. Externally provided sessions
     * are left running, matching the TS cleanup rule for non-owned sessions.
     *
     * @return the close failures keyed by agent key; the registry is cleared even when closing fails
     */
    public Map<String, RuntimeException> closeOwnedSessions() {
        Map<String, RuntimeException> failures = new LinkedHashMap<>();
        for (String agentKey : new LinkedHashSet<>(ownedSessionAgentKeys)) {
            SandboxSession session = sessionsByAgentKey.get(agentKey);
            if (session == null) {
                continue;
            }
            try {
                session.close();
            } catch (RuntimeException error) {
                failures.put(agentKey, error);
            }
        }
        for (String agentKey : ownedSessionAgentKeys) {
            sessionsByAgentKey.remove(agentKey);
            sessionAgentNamesByKey.remove(agentKey);
            manifestsByAgentKey.remove(agentKey);
        }
        ownedSessionAgentKeys.clear();
        currentAgentKey = null;
        return failures;
    }

    /**
     * Plans cleanup without touching live sessions. Mirrors {@code planCleanup} in the TS manager:
     *
     * <ul>
     *   <li>not preserving: close all owned sessions, forget preserved handles, snapshots deletable;</li>
     *   <li>preserving: keep the sessions whose state can be serialized, close only the ones that
     *       cannot be persisted (they would otherwise leak with no way to resume them), and keep their
     *       snapshots;</li>
     *   <li>preserving but nothing can be serialized: fall back to closing everything, because a
     *       "preserved" session that cannot be described is indistinguishable from a leaked one.</li>
     * </ul>
     */
    public SandboxCleanupPlan planCleanup(boolean preserveOwnedSessions) {
        return planCleanup(preserveOwnedSessions, null);
    }

    /**
     * Same as {@link #planCleanup(boolean)} but also accounts for rejected preserved sessions owned by
     * {@code owner}: a rejected session cannot be reattached, so preservation must not keep it alive.
     */
    public SandboxCleanupPlan planCleanup(boolean preserveOwnedSessions, Object owner) {
        return planCleanupInternal(preserveOwnedSessions, owner);
    }

    private SandboxCleanupPlan planCleanupInternal(boolean preserveOwnedSessions, Object owner) {
        if (!preserveOwnedSessions) {
            return new SandboxCleanupPlan(
                new SandboxCleanupPlan.CloseTarget.All(),
                true,
                true,
                SandboxCleanupPlan.SnapshotRetention.DELETE,
                null
            );
        }
        Set<String> serializable = new LinkedHashSet<>();
        for (String agentKey : ownedSessionAgentKeys) {
            SandboxSession session = sessionsByAgentKey.get(agentKey);
            if (session instanceof SandboxSessionStateProvider) {
                serializable.add(agentKey);
            }
        }
        if (serializable.isEmpty()) {
            return new SandboxCleanupPlan(
                new SandboxCleanupPlan.CloseTarget.All(),
                true,
                true,
                SandboxCleanupPlan.SnapshotRetention.DELETE,
                ownedSessionAgentKeys.isEmpty()
                    ? null
                    : new SandboxLifecycleError(
                        "No owned sandbox session can be persisted; cleaning them up instead of "
                            + "preserving unrecoverable sessions.")
            );
        }
        Set<String> ephemeralOnly = new LinkedHashSet<>(ownedSessionAgentKeys);
        ephemeralOnly.removeAll(serializable);
        for (SandboxLivePreservedSessions.Entry rejected
            : SandboxLivePreservedSessions.rejectedEntries(owner)) {
            ephemeralOnly.add(rejected.agentKey());
        }
        if (ephemeralOnly.isEmpty()) {
            return new SandboxCleanupPlan(
                new SandboxCleanupPlan.CloseTarget.None(),
                false,
                false,
                SandboxCleanupPlan.SnapshotRetention.RETAIN,
                null
            );
        }
        return new SandboxCleanupPlan(
            new SandboxCleanupPlan.CloseTarget.Keys(ephemeralOnly),
            false,
            true,
            SandboxCleanupPlan.SnapshotRetention.RETAIN,
            null
        );
    }

    /**
     * Executes the planned closes. Close failures do not stop the loop and do not leave the registry
     * claiming sessions that no longer exist: every targeted key is removed, and failures come back in
     * the result for the caller to report.
     */
    public SandboxCleanupResult executeCleanupPlan(SandboxCleanupPlan plan) {
        SandboxCleanupPlan effective = plan == null ? planCleanup(false) : plan;
        Set<String> targets = new LinkedHashSet<>();
        if (effective.closeTarget() instanceof SandboxCleanupPlan.CloseTarget.All) {
            targets.addAll(ownedSessionAgentKeys);
        } else if (effective.closeTarget() instanceof SandboxCleanupPlan.CloseTarget.Keys keys) {
            targets.addAll(keys.agentKeys());
        }

        Set<String> closed = new LinkedHashSet<>();
        Map<String, RuntimeException> failures = new LinkedHashMap<>();
        for (String agentKey : targets) {
            SandboxSession session = sessionsByAgentKey.get(agentKey);
            if (session == null) {
                continue;
            }
            try {
                session.close();
                closed.add(agentKey);
            } catch (RuntimeException error) {
                failures.put(agentKey, error);
            }
        }

        boolean forgetAll = effective.closeTarget() instanceof SandboxCleanupPlan.CloseTarget.All;
        for (String agentKey : new LinkedHashSet<>(targets)) {
            sessionsByAgentKey.remove(agentKey);
            sessionAgentNamesByKey.remove(agentKey);
            manifestsByAgentKey.remove(agentKey);
            ownedSessionAgentKeys.remove(agentKey);
            if (forgetAll || effective.forgetLivePreservedSessions()) {
                allocatedKeys.remove(agentKey);
            }
            if (agentKey.equals(currentAgentKey)) {
                currentAgentKey = null;
            }
        }

        return new SandboxCleanupResult(
            closed, failures, effective.snapshotRetention()
        );
    }

    /**
     * Prepares a sandbox agent for one turn: allocates its key, ensures a live session, checks the
     * workspace root is reachable, and runs the turn input through the capabilities in definition
     * order. Mirrors {@code prepareAgent} in the TS manager, minus the agent clone (the JVM
     * {@link io.agenticbox.Agent} is final, so the caller composes with the returned pieces).
     *
     * @param runAs user the session commands run as; may be null for the backend default
     */
    public SandboxPreparedAgent prepareAgent(
        String agentName, Manifest manifest, String runAs, List<SandboxCapability> capabilities, List<?> input
    ) {
        String agentKey = allocateAgentKey(agentName);
        return prepareAgentForKey(agentKey, agentName, manifest, runAs, capabilities, input);
    }

    /** Same as {@link #prepareAgent} but reuses an existing registry key instead of allocating one. */
    public SandboxPreparedAgent prepareAgentForKey(
        String agentKey,
        String agentName,
        Manifest manifest,
        String runAs,
        List<SandboxCapability> capabilities,
        List<?> input
    ) {
        SandboxSession session = ensureSession(agentKey, agentName, manifest);
        ensureWorkspaceScopeAccessible(session, manifest, runAs);

        List<SandboxCapability> bound = capabilities == null ? List.of() : List.copyOf(capabilities);
        List<?> processed = input == null ? List.of() : input;
        SandboxCapability memory = null;
        for (SandboxCapability capability : bound) {
            processed = capability.processContext(processed);
            if (memory == null && capability.isMemory()) {
                memory = capability;
            }
        }
        SandboxPreparedAgent.SandboxMemoryBinding activeMemory = memory == null
            ? null
            : new SandboxPreparedAgent.SandboxMemoryBinding(session, memory, runAs);
        return new SandboxPreparedAgent(session, agentKey, agentName, bound, processed, activeMemory);
    }

    /**
     * Fails when the manifest root is not visible from inside the sandbox. A root that cannot be
     * reached would turn every later command into a confusing path error, so it is rejected here.
     */
    void ensureWorkspaceScopeAccessible(SandboxSession session, Manifest manifest, String runAs) {
        if (manifest == null || manifest.root() == null) {
            return;
        }
        if (!session.exists(manifest.root())) {
            throw new SandboxWorkspaceRootNotFoundError(
                "Sandbox workspace root \"" + manifest.root() + "\" is not accessible in the sandbox.",
                Map.of("root", manifest.root(), "runAs", runAs == null ? "" : runAs)
            );
        }
    }

    /**
     * Closes preserved owned sessions remembered for {@code owner}. With {@code rejectedOnly} only the
     * sessions whose reuse was rejected are closed — those cannot be reattached, so leaving them alive
     * leaks a container nobody can reach.
     *
     * <p>Failures keep their registry entry: a session that could not be closed is still alive, and
     * forgetting it would hide the leak.
     */
    public LivePreservedCloseResult closeLivePreservedOwnedSessions(Object owner, boolean rejectedOnly) {
        List<SandboxLivePreservedSessions.Entry> targets = rejectedOnly
            ? SandboxLivePreservedSessions.rejectedEntries(owner)
            : SandboxLivePreservedSessions.entries(owner);
        Set<String> closed = new LinkedHashSet<>();
        Map<String, RuntimeException> errors = new LinkedHashMap<>();
        for (SandboxLivePreservedSessions.Entry entry : targets) {
            try {
                entry.session().close();
                closed.add(entry.agentKey());
                SandboxLivePreservedSessions.forgetHandle(owner, entry.session());
                if (sessionsByAgentKey.get(entry.agentKey()) == entry.session()) {
                    sessionsByAgentKey.remove(entry.agentKey());
                    sessionAgentNamesByKey.remove(entry.agentKey());
                    manifestsByAgentKey.remove(entry.agentKey());
                    ownedSessionAgentKeys.remove(entry.agentKey());
                }
            } catch (RuntimeException error) {
                errors.put(entry.agentKey(), error);
            }
        }
        if (!rejectedOnly) {
            SandboxLivePreservedSessions.forget(owner);
        }
        return new LivePreservedCloseResult(closed, errors);
    }

    private static List<String> readStringList(Object value) {
        List<String> result = new java.util.ArrayList<>();
        if (value instanceof java.util.List<?> list) {
            for (Object item : list) {
                if (item instanceof String text) {
                    result.add(text);
                }
            }
        }
        return result;
    }

    /** Outcome of closing preserved sessions, split by success and failure. */
    public record LivePreservedCloseResult(Set<String> closedAgentKeys,
                                           Map<String, RuntimeException> closeErrors) {
        public LivePreservedCloseResult {
            closedAgentKeys = closedAgentKeys == null ? Set.of() : Set.copyOf(closedAgentKeys);
            closeErrors = closeErrors == null ? Map.of() : Map.copyOf(closeErrors);
        }
    }

    /** Detaches a session without closing it (for example when the caller keeps it alive). */
    public Optional<SandboxSession> detachSession(String agentKey) {
        SandboxSession session = sessionsByAgentKey.remove(agentKey);
        sessionAgentNamesByKey.remove(agentKey);
        manifestsByAgentKey.remove(agentKey);
        ownedSessionAgentKeys.remove(agentKey);
        if (agentKey != null && agentKey.equals(currentAgentKey)) {
            currentAgentKey = null;
        }
        return Optional.ofNullable(session);
    }

    /** Agent names recorded per key; useful for diagnostics and state serialization later. */
    public Map<String, String> sessionAgentNames() {
        return Map.copyOf(sessionAgentNamesByKey);
    }

    /**
     * Serializes the current registry. Only sessions implementing
     * {@link io.agenticbox.sandbox.session.SandboxSessionStateProvider} can be persisted; sessions
     * without a state channel are skipped instead of being written with placeholder state, and an
     * empty result is returned when nothing is persistable.
     *
     * <p>The manifest body of each entry is left empty: the sandbox backend does not own the
     * manifest, so the caller that created the session must supply it when reusing this state.
     */
    public Optional<SerializedSandboxState> serializeState(String currentKey) {
        if (currentKey == null || currentKey.isBlank()) {
            return Optional.empty();
        }
        SandboxSession current = sessionsByAgentKey.get(currentKey);
        if (!(current instanceof SandboxSessionStateProvider currentProvider)) {
            return Optional.empty();
        }
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>();
        for (Map.Entry<String, SandboxSession> item : sessionsByAgentKey.entrySet()) {
            String agentKey = item.getKey();
            if (!(item.getValue() instanceof SandboxSessionStateProvider provider)) {
                continue;
            }
            SandboxSessionStateEnvelope envelope = provider.stateEnvelope();
            entries.put(agentKey, new SerializedSessionEntry(
                envelope.backendId(),
                agentKey,
                sessionAgentNamesByKey.getOrDefault(agentKey, ""),
                envelope,
                false,
                true,
                false
            ));
        }
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        SandboxSessionStateEnvelope currentEnvelope = currentProvider.stateEnvelope();
        return Optional.of(new SerializedSandboxState(
            currentEnvelope.backendId(),
            currentKey,
            sessionAgentNamesByKey.getOrDefault(currentKey, ""),
            currentEnvelope,
            entries
        ));
    }
}
