package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.log.Loggers;
import io.agenticbox.log.SensitiveLogging;
import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.capabilities.MemoryCapability;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.error.SandboxLifecycleError;
import io.agenticbox.sandbox.error.SandboxWorkspaceRootNotFoundError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.memory.SandboxMemoryGenerationManager;
import io.agenticbox.sandbox.memory.SandboxMemoryPhaseRunner;
import io.agenticbox.sandbox.memory.SandboxMemoryRollouts;
import io.agenticbox.sandbox.memory.SandboxMemoryStorage;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.SandboxStateAccess;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.mount.PathGrantRebind;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionState;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import io.agenticbox.sandbox.session.StartableSandboxSession;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import java.util.ArrayList;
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
 * <p><b>Implemented</b>: {@code prepareAgent} (capability negotiation only — the JVM {@code Agent}
 * is immutable and carries no per-agent sandbox knobs to clone), preserved-session adoption
 * ({@code adoptPreservedOwnedSessions}) and resume, cleanup planning with snapshot preservation,
 * memory-generation enqueueing and {@link #serializeState} (delegating the per-session envelope to
 * the client's {@code stateEnvelope} hook, carrying untouched handoff entries forward from the
 * previous state and dropping legacy or released ones).
 *
 * <p><b>Deliberately not implemented</b>: the reference's disposed-session bookkeeping and
 * {@code environmentPreparation: 'client'} handshakes, plus the Docker-specific handoff validation
 * in {@code adoptPreservedOwnedSessions} (no Docker backend is wired in on the JVM side yet). The JVM
 * serializes live sessions only; a client that cannot describe a session yields {@code null} instead
 * of a fabricated state.
 */
public final class SandboxRuntimeManager {

    private final SandboxClient client;
    /** Run state this manager belongs to, if any; its sandbox slot survives across manager rebuilds. */
    private io.agenticbox.state.RunState runState;
    /** Agent index rebuilt from the run state's identity registry, when one was already stored. */
    private Map<String, Object> agentsByKey = new LinkedHashMap<>();

    private final Map<String, SandboxSession> sessionsByAgentKey = new LinkedHashMap<>();
    private final Map<String, String> sessionAgentNamesByKey = new LinkedHashMap<>();
    private final Set<String> ownedSessionAgentKeys = new LinkedHashSet<>();
    /** Agents this manager has claimed for a run, keyed by identity (mirrors {@code acquiredAgents}). */
    private final Map<Object, Integer> acquiredAgents =
        java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    /** Prepared instances per agent identity, invalidated by session or manifest signature changes. */
    private final PreparedAgentCache<Object> preparedAgents = new PreparedAgentCache<>();
    /** Manifest each live session was created (or last validated) with, for mount-topology guards. */
    private final Map<String, Manifest> manifestsByAgentKey = new LinkedHashMap<>();
    private final Set<String> allocatedKeys = new TreeSet<>();
    /**
     * Sessions whose start hook already ran. Keyed by identity, mirroring the reference's
     * {@code sessionStartPromises} map: provided and resumed sessions may be shared by several agents
     * in one run, so their provider-specific start hook has to stay idempotent.
     */
    private final Map<SandboxSession, Boolean> startedSessions =
        new java.util.IdentityHashMap<>();
    private String currentAgentKey;

    /** Run-level configuration the reference reads from {@code sandboxConfig}, or null. */
    private final io.agenticbox.sandbox.client.SandboxRunConfig runConfig;

    public SandboxRuntimeManager(SandboxClient client) {
        this(client, (io.agenticbox.sandbox.client.SandboxRunConfig) null, null);
    }

    /** Binds the manager to the run's sandbox configuration as well as the client. */
    public SandboxRuntimeManager(SandboxClient client,
                                 io.agenticbox.sandbox.client.SandboxRunConfig runConfig) {
        this(client, runConfig, null);
    }

    /**
     * Binds the manager to {@code runState}, mirroring the constructor of the TS manager: an existing
     * identity registry is reused, so a rebuilt manager keeps the agent keys the previous turn
     * allocated instead of handing the same agent a second key. Without a registry the key set stays
     * empty and callers allocate keys as they go.
     */
    public SandboxRuntimeManager(SandboxClient client, io.agenticbox.state.RunState runState) {
        this(client, null, runState);
    }

    /**
     * Binds the manager to the client, the run configuration and the run state. The configuration
     * carries the snapshot, backend options, concurrency ceilings and archive limits the reference
     * threads through {@code createSession} and {@code resumeSandboxSession}.
     */
    public SandboxRuntimeManager(SandboxClient client,
                                 io.agenticbox.sandbox.client.SandboxRunConfig runConfig,
                                 io.agenticbox.state.RunState runState) {
        this.client = client;
        this.runConfig = runConfig;
        this.runState = runState;
        if (runState == null) {
            return;
        }
        SandboxRunStateIdentities.get(runState).ifPresent(registry -> {
            allocatedKeys.addAll(registry.agentKeys().values());
            agentsByKey.putAll(registry.agentsByKey());
        });
    }

    public String backendId() {
        return client.backendId();
    }

    /**
     * Snapshot a fresh session restores first, mirroring {@code resolveSnapshotSpec}: an explicit
     * snapshot wins, a client that accepts default options gets a local snapshot, and one that does
     * not is left to its own defaults.
     */
    private io.agenticbox.sandbox.snapshot.SnapshotSpec resolveSnapshotSpec() {
        if (runConfig != null && runConfig.snapshot() != null) {
            return runConfig.snapshot();
        }
        return client.supportsDefaultOptions()
            ? io.agenticbox.sandbox.snapshot.LocalSnapshotSpec.of()
            : null;
    }

    private io.agenticbox.sandbox.client.SandboxClientOptions runOptions() {
        return runConfig == null ? null : runConfig.options();
    }

    private io.agenticbox.sandbox.client.SandboxConcurrencyLimits runConcurrencyLimits() {
        return runConfig == null ? null : runConfig.concurrencyLimits();
    }

    private io.agenticbox.sandbox.archive.SandboxArchiveLimits runArchiveLimits() {
        return runConfig == null ? null : runConfig.archiveLimits();
    }

    /**
     * Pushes the run's archive limits onto a session that enforces them, mirroring
     * {@code applyArchiveLimits}. Without configured limits the session keeps whatever it was
     * created with, so nothing is overwritten with a default.
     */
    private void applyArchiveLimits(SandboxSession session) {
        if (runConfig == null || runConfig.archiveLimits() == null || session == null) {
            return;
        }
        session.setArchiveLimits(runConfig.archiveLimits());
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
        return ensureSession(agentKey, agentName, manifest, null);
    }

    /**
     * Mirrors {@code ensureSession} in {@code runtime/manager.ts} for a caller that already holds a
     * running session, such as {@code sandboxConfig.session} there: an existing live session still
     * wins, and otherwise the provided one is reused after an additive manifest update.
     *
     * <p>Only the additive delta reaches the provider. Root, environment, users, groups and mounts
     * cannot change on a running session, so a caller that needs them must resume or create instead —
     * {@link ProvidedSessionManifest#validateUpdate} refuses those edits with a {@link UserError}.</p>
     *
     * @param providedSession session the caller already started, or null to create one
     */
    public SandboxSession ensureSession(
        String agentKey, String agentName, Manifest manifest, SandboxSession providedSession
    ) {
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

        if (providedSession != null) {
            return reuseProvidedSession(agentKey, agentName, manifest, providedSession);
        }

        // The create path resolves the manifest the same way the reference does: capabilities rewrite it,
        // a docker backend refuses in-container mounts, and a purely default manifest stays withheld.
        SandboxAgentPreparation.ConfiguredManifest configured =
            SandboxAgentPreparation.resolveConfiguredManifest(
                manifest, null, null, null, List.of(), client.backendId());
        SandboxSession created;
        try {
            // A null manifest is valid: the client decides whether it needs one to create the session.
            // Anything the caller configured is passed on, even a default manifest, because only the
            // absence of configuration leaves the provider's natural root defaults untouched.
            Manifest manifestForCreate =
                configured.passToCreate() ? preparedManifestForCreate(configured.manifest()) : null;
            // Mirrors the reference's {@code sandbox.create_session} span, which records which agent and
            // backend the container was created for.
            Map<String, Object> createSpanData = new LinkedHashMap<>();
            createSpanData.put("agent_name", agentName);
            createSpanData.put("backend_id", client.backendId());
            // The run configuration reaches the provider the same way the reference passes it:
            // an explicit snapshot (else a local default for clients that accept one), the backend
            // options, the per-create concurrency ceilings and the archive limits.
            SandboxClientCreateArgs createArgs = new SandboxClientCreateArgs(
                resolveSnapshotSpec(), manifestForCreate, runOptions(), runConcurrencyLimits(),
                runArchiveLimits());
            created = SandboxSpans.withSandboxSpan(
                "sandbox.create_session", createSpanData, span -> client.create(createArgs));
        } catch (RuntimeException error) {
            // Nothing was registered, so there is nothing to close; surface the original failure.
            throw error;
        }
        if (created == null) {
            throw new UserError("sandbox client returned no session.", null);
        }
        // Applied before start, mirroring the reference: a session that starts already knows the
        // archive ceilings its snapshots must respect.
        applyArchiveLimits(created);
        // Boot before registering, mirroring the reference: a session that cannot start is closed and
        // never becomes the agent's session, so the next attempt creates a fresh one.
        try {
            ensureSessionStarted(created, agentName, "create", false);
        } catch (RuntimeException error) {
            try {
                created.close();
            } catch (RuntimeException cleanupError) {
                SensitiveLogging.logModelAndToolActionWarning(
                    Loggers.getLogger("openai-agents:sandbox"),
                    "Failed to clean up sandbox after startup failure:", cleanupError);
            }
            throw error;
        }
        registerSession(agentKey, agentName, created, true);
        if (configured.passToCreate()) {
            // The session keeps its own topology but adopts the caller's runtime policies, so later
            // resumes compare credentials against what actually ran rather than what was requested.
            TrustedSessionManifest trusted = trustedManifestForCreatedSession(
                created, configured.manifest());
            manifestsByAgentKey.put(agentKey, trusted.manifest());
            // Authority flows from the manifest the session actually holds, exactly as the reference
            // records it, so a later resume compares against the same base.
            LiveMountAuthority.recordLiveMountCredentialAuthority(trusted.manifest(), trusted.source());
            LiveMountAuthority.captureLiveMountCredentialAuthorityIfAbsent(trusted.manifest(), null);
        }
        return created;
    }

    /**
     * Derives the manifest a created session is trusted with. Mirrors the reference's
     * {@code manifestWithTrustedRuntimePolicies} step: a client that prepared the environment keeps
     * the manifest it was given, while every other client's session manifest contributes its entries
     * and users and takes the environment and policies from the caller.
     *
     * <p>A session that cannot describe its state has nothing to merge, so the configured manifest is
     * used as-is.</p>
     */
    /** The manifest a created session is trusted with, plus the manifest its authority derives from. */
    private record TrustedSessionManifest(Manifest manifest, Manifest source) {
    }

    /**
     * Derives the manifest a created session is trusted with. Mirrors the reference's
     * {@code manifestWithTrustedRuntimePolicies} and {@code bindClientPreparedTrustedManifest} steps:
     * a client that prepared the environment reports the manifest it applied, so its authority is
     * merged; every other client's session keeps its own topology and adopts the caller's policies.
     *
     * <p>A session that cannot describe its state has nothing to merge, so the configured manifest is
     * used as-is alongside itself.</p>
     */
    private TrustedSessionManifest trustedManifestForCreatedSession(
        SandboxSession session, Manifest configured
    ) {
        if (!(session instanceof SandboxSessionStateProvider)) {
            return new TrustedSessionManifest(configured, configured);
        }
        Manifest sessionManifest;
        try {
            sessionManifest = SessionManifestHost.of(session).currentManifest();
        } catch (RuntimeException error) {
            return new TrustedSessionManifest(configured, configured);
        }
        if (sessionManifest == null) {
            return new TrustedSessionManifest(configured, configured);
        }
        Manifest merged = client.preparesEnvironment()
            ? ResumeManifestVerifier.mergeClientPreparedManifestAuthority(sessionManifest, configured)
            : LiveMountAuthority.manifestWithTrustedRuntimePolicies(sessionManifest, configured);
        return new TrustedSessionManifest(merged, sessionManifest);
    }

    /**
     * Prepares the manifest handed to {@code client.create()}, mirroring the reference: a client that
     * owns environment preparation receives a clone with its deferred values intact, because it is the
     * one that will resolve them; every other client receives fully resolved values, validated against
     * the mount credential boundaries first.
     */
    private Manifest preparedManifestForCreate(Manifest target) {
        if (client.preparesEnvironment()) {
            MountSecurity.validateMountEnvironmentCredentialBoundaries(
                target, Map.of(), true);
            return io.agenticbox.sandbox.manifest.ManifestCopies.cloneManifest(target);
        }
        return MountSecurity.resolveAndValidateMountEnvironment(target);
    }

    /**
     * Reuses an already-running provided session: validates its state, resolves the configured
     * manifest, and applies only the additive delta the target adds.
     *
     * <p>Unlike a created session, the provided one is not owned by this runtime, so closing it stays
     * the caller's job. The run-as user is not injected because the session already exists with the
     * user it was started under.</p>
     */
    private SandboxSession reuseProvidedSession(
        String agentKey, String agentName, Manifest manifest, SandboxSession providedSession
    ) {
        if (!(providedSession instanceof SandboxSessionStateProvider provider)) {
            throw new UserError(
                "A provided sandbox session must expose its state envelope so the runtime can validate "
                    + "it before reusing it.", null);
        }
        SandboxStateAccess.assertUsable(provider.stateEnvelope());
        // A provided session is already running, so its runtime limits can only be reassigned, never
        // provisioned. Mirrors the reference applying archive limits before the additive delta.
        applyArchiveLimits(providedSession);
        Manifest providedManifest = SessionManifestHost.of(providedSession).currentManifest();

        SandboxAgentPreparation.ConfiguredManifest configured =
            SandboxAgentPreparation.resolveConfiguredManifest(
                manifest, null, providedManifest, null, List.of(), client.backendId());
        if (client.preparesEnvironment()
            && (manifestHasDeferredEnvironmentValues(configured.manifest())
                || manifestHasDeferredEnvironmentValues(providedManifest))) {
            throw new UserError(
                "Client-owned environment preparation cannot revalidate deferred environment values for "
                    + "an already-running provided session. Resume the session through the client instead.",
                null);
        }
        // Provided sessions are already running, so only a safe additive manifest delta can be
        // applied instead of reprovisioning root, env, users, groups, or mounts.
        awaitManifestApply(SessionManifestHost.apply(providedSession, configured.manifest(), null));
        ensureSessionStarted(providedSession, agentName, "provided", true);
        registerSession(agentKey, agentName, providedSession, false);
        return providedSession;
    }

    /**
     * Reports whether any environment value is a reference or resolver-backed, mirroring
     * {@code manifestHasDeferredEnvironmentValues} in {@code runtime/manager.ts}. A client that owns
     * environment preparation resolves those itself, so only it can revalidate them.
     */
    static boolean manifestHasDeferredEnvironmentValues(Manifest manifest) {
        if (manifest == null) {
            return false;
        }
        for (io.agenticbox.sandbox.manifest.Environment value : manifest.environment().values()) {
            if (io.agenticbox.sandbox.manifest.EnvValueReferences.isReference(value)
                || value.hasResolver()) {
                return true;
            }
        }
        return false;
    }

    /** Joins a manifest mutation, unwrapping the completion exception so callers see the real cause. */
    private static void awaitManifestApply(java.util.concurrent.CompletableFuture<Manifest> mutation) {
        try {
            mutation.join();
        } catch (java.util.concurrent.CompletionException error) {
            if (error.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw error;
        }
    }

    /**
     * Runs the session's boot hook if it has one. Mirrors {@code ensureSessionStarted} in
     * {@code runtime/manager.ts}:
     *
     * <ul>
     *   <li>a session that is not {@link StartableSandboxSession} needs no boot;</li>
     *   <li>with {@code oncePerSession} the hook runs at most once per session object, because
     *       provided and resumed sessions can be shared by several agents in one run;</li>
     *   <li>a session that reports {@link StartableSandboxSession#running()} {@code TRUE} is treated as
     *       already booted; {@code null} means unknown and still starts it;</li>
     *   <li>a failed start forgets the record so the next call retries rather than skipping a boot that
     *       never completed.</li>
     * </ul>
     *
     * <p>The call is wrapped in a {@code sandbox.start} span with the agent name, as in the reference.
     */
    public void ensureSessionStarted(
        SandboxSession session, String agentName, String reason, boolean oncePerSession
    ) {
        if (!(session instanceof StartableSandboxSession startable)) {
            return;
        }
        if (oncePerSession && startedSessions.containsKey(session)) {
            return;
        }
        if (Boolean.TRUE.equals(startable.running())) {
            if (oncePerSession) {
                startedSessions.put(session, Boolean.TRUE);
            }
            return;
        }

        Map<String, Object> spanData = new LinkedHashMap<>();
        spanData.put("agent_name", agentName);
        try {
            SandboxSpans.withSandboxSpan("sandbox.start", spanData, span -> {
                startable.start(reason);
                return null;
            });
        } catch (RuntimeException error) {
            startedSessions.remove(session);
            throw error;
        }
        if (oncePerSession) {
            startedSessions.put(session, Boolean.TRUE);
        }
    }

    /** Forgets the boot record for a session, so a later {@code ensureSessionStarted} starts it again. */
    void forgetStartedSession(SandboxSession session) {
        startedSessions.remove(session);
    }

    /**
     * Drops every agent key that still maps to {@code session} and returns them. Mirrors
     * {@code detachSessionAliases}: one live handle can be registered under several keys ({@code name},
     * {@code name_2}), and replacing or closing it must not leave an alias pointing at a dead session.
     */
    public Set<String> detachSessionAliases(SandboxSession session) {
        Set<String> detached = new LinkedHashSet<>();
        if (session == null) {
            return detached;
        }
        for (Map.Entry<String, SandboxSession> entry : new LinkedHashMap<>(sessionsByAgentKey).entrySet()) {
            if (entry.getValue() != session) {
                continue;
            }
            detached.add(entry.getKey());
            sessionsByAgentKey.remove(entry.getKey());
            sessionAgentNamesByKey.remove(entry.getKey());
            ownedSessionAgentKeys.remove(entry.getKey());
            if (entry.getKey().equals(currentAgentKey)) {
                currentAgentKey = null;
            }
        }
        if (!detached.isEmpty()) {
            startedSessions.remove(session);
            // The keys stay allocated: the reference only drops the session mapping, so a later
            // prepare reuses the same key instead of inventing a second alias for one agent.
            allocatedKeys.addAll(detached);
        }
        for (String agentKey : detached) {
            manifestsByAgentKey.remove(agentKey);
        }
        return detached;
    }

    /**
     * Outcome of {@link #inspectLivePreservedOwnedSessionReuse}. Mirrors
     * {@code LivePreservedOwnedSessionReuseDecision}.
     *
     * @param entry the live handle under inspection
     * @param reusable true when the handle may serve this turn as-is
     * @param mountAuthorityChanged true when the handle must be discarded and recreated rather than
     *     merely skipped, because the authority it was created under no longer matches
     */
    public record LiveReuseDecision(
        SandboxLivePreservedSessions.Entry entry, boolean reusable, boolean mountAuthorityChanged
    ) {}

    /**
     * Decides whether a preserved live handle may be reused, mirroring
     * {@code inspectLivePreservedOwnedSessionReuse} in {@code runtime/manager.ts}.
     *
     * <p>Reuse is not free: the handle still runs with whatever credentials and mounts it was created
     * under. So a handle is refused when its mount authority no longer matches current trusted
     * configuration, when the trusted manifest cannot be restored at all, when the persisted state is
     * marked unsafe, or when the client says it cannot reuse it. A refused handle is recorded as
     * rejected and the caller is told whether this needs a fresh creation (so the persisted entry must
     * not be resumed either) or only a skip.</p>
     *
     * @param owner token the live preserved registry was populated under
     * @param liveManifest manifest the handle actually runs with; null falls back to the persisted record
     * @return the decision, or empty when no live handle is registered for {@code agentKey}
     */
    public Optional<LiveReuseDecision> inspectLivePreservedOwnedSessionReuse(
        Object owner,
        String agentKey,
        SerializedSessionEntry entry,
        Manifest liveManifest,
        Manifest trustedManifest,
        boolean trustedManifestAlreadyResolved
    ) {
        Optional<SandboxLivePreservedSessions.Entry> found = entry == null
            ? Optional.empty()
            : SandboxLivePreservedSessions.livePreservedSession(owner, backendId(), agentKey, entry);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        SandboxLivePreservedSessions.Entry live = found.get();
        boolean freshCreationOnRejection =
            client.preservedOwnedSessionReuseRejectionRequiresFreshCreation();

        if (live.reuseRejected()) {
            // Already rejected on an earlier turn: do not re-derive a decision, just carry the verdict.
            return Optional.of(new LiveReuseDecision(live, false, freshCreationOnRejection));
        }

        Manifest resolvedTrusted = trustedManifestAlreadyResolved
            ? trustedManifest
            : ResumeManifestVerifier.resolveTrustedManifestForResume(client, trustedManifest);
        if ("docker".equals(client.backendId()) && resolvedTrusted == null) {
            throw new UserError(
                "Docker RunState resume requires a current trusted manifest for the sandbox agent.", null);
        }
        Manifest liveState = liveManifest != null
            ? liveManifest
            : entry == null || entry.sessionState().manifest().isEmpty()
                ? null : ManifestRecords.deserialize(entry.sessionState().manifest());

        boolean reject = false;
        boolean authorityChanged = false;
        if (entry != null && SandboxStateAccess.isUnsafe(entry.sessionState())) {
            reject = true;
            authorityChanged = true;
        } else if (resolvedTrusted == null
            || LiveMountAuthority.manifestHasNonResumableMountAuthority(resolvedTrusted)
            || liveState == null
            || !LiveMountAuthority.liveMountCredentialAuthorityMatches(liveState, resolvedTrusted)) {
            reject = true;
            authorityChanged = true;
        } else if ("docker".equals(client.backendId()) && !client.preparesEnvironment()
            && liveState.environment().keySet().stream()
                .anyMatch(key -> !resolvedTrusted.environment().containsKey(key))) {
            // Docker cannot add or drop environment variables on a running container: a variable the
            // handle was created with and current configuration no longer carries is unrecoverable.
            reject = true;
        }

        if (reject) {
            SandboxLivePreservedSessions.rejectHandle(owner, live.session());
            return Optional.of(new LiveReuseDecision(live, false, authorityChanged));
        }
        return Optional.of(new LiveReuseDecision(live, true, false));
    }

    /**
     * Discards a live handle whose mount authority no longer matches, mirroring
     * {@code discardLiveSessionWithChangedMountAuthority}: every alias of the same handle is detached,
     * its persisted entries are flagged for fresh creation so a later turn cannot resume authority that
     * was just declared stale, and the handle is closed.
     *
     * @return the updated state, or null when nothing changed; the same instance means no change
     */
    public SerializedSandboxState discardLiveSessionWithChangedMountAuthority(
        Object owner, LiveReuseDecision decision, SerializedSandboxState state
    ) {
        if (decision == null || decision.entry() == null) {
            return state;
        }
        SandboxSession session = decision.entry().session();
        Set<String> agentKeys = new LinkedHashSet<>();
        agentKeys.add(decision.entry().agentKey());
        for (SandboxLivePreservedSessions.Entry alias : SandboxLivePreservedSessions.entries(owner)) {
            if (alias.session() == session) {
                agentKeys.add(alias.agentKey());
            }
        }
        agentKeys.addAll(detachSessionAliases(session));

        SerializedSandboxState updated = markSerializedSessionsRequireFreshCreation(state, agentKeys);
        for (String agentKey : agentKeys) {
            sessionsByAgentKey.remove(agentKey);
            sessionAgentNamesByKey.remove(agentKey);
            ownedSessionAgentKeys.remove(agentKey);
        }
        cleanupSession(session);
        SandboxLivePreservedSessions.forgetHandle(owner, session);
        return updated;
    }

    /**
     * The error the reference raises when a backend cannot verify remote ownership of a sandbox it
     * would have to replace from untrusted serialized state, mirroring
     * {@code serializedOwnedSessionReplacementError}.
     */
    private UserError serializedOwnedSessionReplacementError() {
        return new UserError(
            "Sandbox client \"" + client.backendId() + "\" cannot safely replace an owned sandbox from "
                + "untrusted serialized state because remote ownership cannot be verified. Reconnect "
                + "through a caller-managed sandbox selection, or explicitly clean up the old sandbox "
                + "before starting a new run.",
            null
        );
    }

    /**
     * Flags the persisted entries of {@code agentKeys} as requiring a fresh creation, mirroring
     * {@code markSerializedSessionsRequireFreshCreation}. The state is immutable, so the updated state
     * comes back; the same instance means nothing changed.
     */
    public SerializedSandboxState markSerializedSessionsRequireFreshCreation(
        SerializedSandboxState state, Set<String> agentKeys
    ) {
        return state == null ? null : state.withSessionsRequiringFreshCreation(agentKeys);
    }

    /**
     * Drops the persisted entries of {@code agentKeys} unless a live handle is still registered for
     * them, mirroring {@code invalidateSerializedSessions}. Returns empty when the state became empty,
     * which tells the caller to persist nothing.
     */
    public Optional<SerializedSandboxState> invalidateSerializedSessions(
        SerializedSandboxState state, Set<String> agentKeys, Set<String> agentKeysWithLiveHandles
    ) {
        Set<String> removable = new LinkedHashSet<>(agentKeys == null ? Set.of() : agentKeys);
        if (agentKeysWithLiveHandles != null) {
            removable.removeAll(agentKeysWithLiveHandles);
        }
        if (state == null || removable.isEmpty()) {
            return Optional.ofNullable(state);
        }
        return state.withoutSessions(removable, false);
    }

    /**
     * Handles a preserved live handle whose reuse was rejected, mirroring
     * {@code prepareRejectedLiveSessionReplacement}: the handle is marked rejected, and unless the
     * backend is Docker (where the caller must keep the handle to hand it off) it is detached and
     * closed immediately — a rejected handle that stays open is a leak.
     *
     * @return the rejected entry that still needs replacing, or empty when the handle was released
     */
    public Optional<SandboxLivePreservedSessions.Entry> prepareRejectedLiveSessionReplacement(
        Object owner, SandboxLivePreservedSessions.Entry decision, boolean reusable
    ) {
        if (decision == null || reusable) {
            return Optional.empty();
        }
        SandboxLivePreservedSessions.rejectHandle(owner, decision.session());
        if ("docker".equals(backendId())) {
            return Optional.of(decision);
        }
        detachSessionAliases(decision.session());
        cleanupSession(decision.session());
        SandboxLivePreservedSessions.forgetHandle(owner, decision.session());
        return Optional.empty();
    }

    /**
     * Swaps a rejected preserved handle for a freshly created session, mirroring
     * {@code replaceRejectedLiveSession}. The replacement is registered as a rejected handle first so a
     * failure mid-way still leaves it tracked for cleanup; then the rejected handle and any sibling
     * rejected handles for the same agent key are closed. Cleanup failures are reported, never swallowed:
     * a leaked sandbox is worse than a failed turn.
     */
    public SandboxSession replaceRejectedLiveSession(
        Object owner, SandboxLivePreservedSessions.Entry rejected, SandboxSession replacement
    ) {
        if (rejected == null) {
            return replacement;
        }
        SandboxLivePreservedSessions.rememberRejectedHandle(owner, rejected, replacement);
        detachSessionAliases(rejected.session());
        try {
            cleanupSession(rejected.session());
        } catch (RuntimeException rejectedCleanupError) {
            try {
                cleanupSession(replacement);
                SandboxLivePreservedSessions.forgetHandle(owner, replacement);
            } catch (RuntimeException replacementCleanupError) {
                throw new SandboxLifecycleError(
                    "Failed to close the rejected live sandbox session and its replacement.",
                    Map.of("errors", List.of(rejectedCleanupError, replacementCleanupError)));
            }
            throw rejectedCleanupError;
        }
        SandboxLivePreservedSessions.forgetHandle(owner, rejected.session());

        List<RuntimeException> siblingCleanupErrors = new java.util.ArrayList<>();
        for (SandboxLivePreservedSessions.Entry sibling : SandboxLivePreservedSessions.entries(owner)) {
            if (!sibling.reuseRejected()
                || !sibling.agentKey().equals(rejected.agentKey())
                || sibling.session() == replacement) {
                continue;
            }
            detachSessionAliases(sibling.session());
            try {
                cleanupSession(sibling.session());
                SandboxLivePreservedSessions.forgetHandle(owner, sibling.session());
            } catch (RuntimeException error) {
                siblingCleanupErrors.add(error);
            }
        }
        if (!siblingCleanupErrors.isEmpty()) {
            try {
                cleanupSession(replacement);
                SandboxLivePreservedSessions.forgetHandle(owner, replacement);
            } catch (RuntimeException replacementCleanupError) {
                siblingCleanupErrors.add(replacementCleanupError);
            }
            throw new SandboxLifecycleError(
                "Failed to close rejected live sandbox session handles and their replacement.",
                Map.of("errors", List.copyOf(siblingCleanupErrors)));
        }
        SandboxLivePreservedSessions.forgetHandle(owner, replacement);
        return replacement;
    }

    /**
     * Resumes caller-supplied session state, mirroring the {@code explicitSessionStateInput} path in
     * the reference's {@code resumeSessionForAgent}: the state is rebuilt by
     * {@link SandboxExplicitSessionState#prepare} before the client sees it, so no authority from the
     * caller's copy reaches a backend unchecked.
     *
     * <p>The resumed session is registered as owned, because this runtime now holds the only live handle
     * to it and must close it. A resume failure leaves no registration behind, so the caller can fall
     * back to a fresh session instead of inheriting a half-attached one.</p>
     *
     * @param trustedManifest manifest this runtime verified as current; null is refused
     * @throws io.agenticbox.error.UserError when the client cannot resume or the state cannot be resumed
     * @throws io.agenticbox.sandbox.error.SandboxMountError when the state disagrees with trusted authority
     */
    public SandboxSession resumeExplicitSessionState(
        String agentKey,
        String agentName,
        SandboxSessionStateEnvelope state,
        Manifest trustedManifest
    ) {
        if (agentKey == null || agentKey.isBlank()) {
            throw new UserError("sandbox session resume requires an agent key.", null);
        }
        if (state == null) {
            throw new UserError("sandbox session resume requires persisted state.", null);
        }
        SandboxExplicitSessionState.Prepared prepared =
            SandboxExplicitSessionState.prepare(client, state, trustedManifest, false);
        SandboxResumeClient resumeClient = (SandboxResumeClient) client;

        Map<String, Object> spanData = new LinkedHashMap<>();
        spanData.put("agent_name", agentName);
        spanData.put("backend_id", client.backendId());
        // The run configuration reaches the reattached session exactly as the reference passes it:
        // archive limits and backend options for this call, nothing else.
        SandboxSession resumed = SandboxSpans.withSandboxSpan("sandbox.resume_session", spanData, span ->
            resumeClient.resume(new SandboxResumeClient.ResumeArgs(
                state, prepared.resumeManifest(), runArchiveLimits(), runOptions())));
        applyArchiveLimits(resumed);

        allocatedKeys.add(agentKey);
        registerSession(agentKey, agentName, resumed, true);
        manifestsByAgentKey.put(agentKey, prepared.resumeManifest());
        LiveMountAuthority.captureLiveMountCredentialAuthorityIfAbsent(prepared.resumeManifest(), null);
        return resumed;
    }

    /** A session this manager will serve for an agent, plus the state the caller should persist. */
    public record SessionEnsured(SandboxSession session, SerializedSandboxState state) {}

    /**
     * Ensures an agent has a session, resuming its persisted one when that is still safe and creating a
     * fresh session otherwise. Mirrors the tail of {@code ensureSession} in {@code runtime/manager.ts}
     * (resume → create), which the plain {@link #ensureSession} entry cannot express because it has no
     * state to resume from.
     *
     * <p>The manifest's own credential boundaries are checked before anything is resumed: a resume
     * that would hand a backend a manifest it must refuse is cheaper to reject here. A live session
     * already registered for the key wins over both paths — it is the same container, so reviving
     * would leave the old one running.</p>
     *
     * @param owner token the preserved-handle registry was populated under
     * @param state persisted state, or null when the run carries none
     */
    public SessionEnsured ensureResumedSession(
        Object owner, String agentKey, String agentName, Manifest manifest, SerializedSandboxState state
    ) {
        if (agentKey == null || agentKey.isBlank()) {
            throw new UserError("sandbox session requires an agent key.", null);
        }
        if (sessionsByAgentKey.containsKey(agentKey)) {
            if (sessionsByAgentKey.get(agentKey) instanceof SandboxSessionStateProvider provider) {
                SandboxStateAccess.assertUsable(provider.stateEnvelope());
            }
            return new SessionEnsured(ensureSession(agentKey, agentName, manifest), state);
        }
        MountSecurity.validateMountCredentialBoundaries(manifest);
        AgentResumeOutcome outcome =
            resumeSerializedSessionForAgent(owner, agentKey, agentName, state, manifest);
        if (outcome.session().isPresent()) {
            // Mirrors the reference's {@code ensureSessionStarted(session, agent, 'resume')}: a client
            // that hands back a bootable session gets it started before the turn runs in it.
            ensureSessionStarted(outcome.session().get(), agentName, "resume", false);
            return new SessionEnsured(outcome.session().get(), outcome.state());
        }
        return new SessionEnsured(ensureSession(agentKey, agentName, manifest), outcome.state());
    }

    /** Outcome of {@link #resumeSerializedSessionForAgent}: the session, plus the state to persist. */
    public record AgentResumeOutcome(Optional<SandboxSession> session, SerializedSandboxState state) {}

    /**
     * Resumes one agent's persisted session, or reports that it must create a fresh one. Mirrors
     * {@code resumeSessionForAgent} in {@code runtime/manager.ts}, minus the explicit-session-state
     * branch (that is {@link #resumeExplicitSessionState}, which the caller chooses instead).
     *
     * <p>The order is the contract: a live handle this runtime still holds is preferred to a revive,
     * because reviving starts a second sandbox for the same work; a handle whose authority moved is
     * discarded before the persisted entry is considered; only then is the entry deserialized and
     * handed to the backend. Each branch that abandons the entry also says what happens to the state,
     * so the caller never persists an entry this method just proved unusable.</p>
     *
     * @param owner token the preserved-handle registry was populated under
     * @param state persisted state, or null
     */
    public AgentResumeOutcome resumeSerializedSessionForAgent(
        Object owner, String agentKey, String agentName, SerializedSandboxState state,
        Manifest trustedManifest
    ) {
        if (agentKey == null || agentKey.isBlank()) {
            throw new UserError("sandbox session resume requires an agent key.", null);
        }
        Set<String> keys = Set.of(agentKey);
        Optional<SerializedSessionEntry> found =
            state == null ? Optional.empty() : state.entryForAgent(agentKey);
        if (found.isPresent()) {
            SandboxSessionStateAssertions.assertEnvelope(client, found.get().sessionState());
        }
        boolean clientPreparesEnvironment = client.preparesEnvironment();
        Manifest resolvedTrusted = clientPreparesEnvironment
            ? ResumeManifestVerifier.resolveTrustedManifestForResume(client, trustedManifest)
            : trustedManifest;

        Optional<LiveReuseDecision> liveDecision = inspectLivePreservedOwnedSessionReuse(
            owner, agentKey, found.orElse(null), null, resolvedTrusted, clientPreparesEnvironment);

        SerializedSessionEntry entry = found.orElse(null);
        if (entry != null && entry.requiresFreshCreation()) {
            if (liveDecision.isPresent()) {
                return new AgentResumeOutcome(Optional.empty(),
                    discardLiveSessionWithChangedMountAuthority(owner, liveDecision.get(), state));
            }
            throw serializedOwnedSessionReplacementError();
        }
        if (liveDecision.isPresent() && liveDecision.get().reusable()) {
            return new AgentResumeOutcome(Optional.of(liveDecision.get().entry().session()), state);
        }
        if (liveDecision.isPresent() && liveDecision.get().mountAuthorityChanged()) {
            // A rejected handle already cost this turn its sandbox; resuming the persisted entry would
            // re-derive a decision that was just declared stale.
            return new AgentResumeOutcome(Optional.empty(),
                discardLiveSessionWithChangedMountAuthority(owner, liveDecision.get(), state));
        }
        if (client.serializedSessionStateRequiresFreshCreation()
            || MountSecurity.manifestHasInContainerMounts(resolvedTrusted)
            || LiveMountAuthority.manifestHasNonResumableMountAuthority(resolvedTrusted)
            || SandboxSessionStateAssertions.entryRequiresFreshMountAuthority(entry)) {
            if (liveDecision.isPresent()) {
                return new AgentResumeOutcome(Optional.empty(),
                    discardLiveSessionWithChangedMountAuthority(owner, liveDecision.get(), state));
            }
            return new AgentResumeOutcome(Optional.empty(),
                invalidateSerializedSessions(state, keys, null).orElse(null));
        }
        if (!(client instanceof SandboxResumeClient resumeClient)) {
            if (entry != null) {
                throw new UserError(
                    "Sandbox client must implement resume() to restore sandbox session state.", null);
            }
            return new AgentResumeOutcome(Optional.empty(), state);
        }

        Optional<SandboxSessionState> deserialized = SandboxSessionStateDeserializer.deserialize(
            client, entry, resolvedTrusted, clientPreparesEnvironment,
            SandboxSessionStateDeserializer.fromProviderManifest());
        if (deserialized.isEmpty()) {
            return new AgentResumeOutcome(Optional.empty(), state);
        }
        SandboxSessionState restored = deserialized.get();
        if (client.requiresFreshCreationForOptions(entry.sessionState())) {
            if (liveDecision.isPresent()) {
                return new AgentResumeOutcome(Optional.empty(),
                    discardLiveSessionWithChangedMountAuthority(owner, liveDecision.get(), state));
            }
            throw serializedOwnedSessionReplacementError();
        }

        Optional<SandboxLivePreservedSessions.Entry> rejected =
            prepareRejectedLiveSessionReplacement(owner, liveDecision.map(LiveReuseDecision::entry).orElse(null), false);
        SandboxSessionStateEnvelope reboundEnvelope = reboundEnvelope(restored, entry.sessionState());
        Map<String, Object> spanData = new LinkedHashMap<>();
        spanData.put("agent_name", agentName);
        spanData.put("backend_id", client.backendId());
        SandboxSession resumed = SandboxSpans.withSandboxSpan(
            "sandbox.resume_session", spanData, span ->
                resumeClient.resume(new SandboxResumeClient.ResumeArgs(reboundEnvelope, restored.manifest())));

        SandboxSession finalSession = replaceRejectedLiveSession(owner, rejected.orElse(null), resumed);
        allocatedKeys.add(agentKey);
        registerSession(agentKey, agentName, finalSession, true);
        manifestsByAgentKey.put(agentKey, restored.manifest());
        LiveMountAuthority.captureLiveMountCredentialAuthorityIfAbsent(restored.manifest(), null);
        return new AgentResumeOutcome(Optional.of(finalSession), state);
    }

    /**
     * Rebuilds the envelope a backend resumes from: the rebound manifest, with the redaction markers
     * already spent, and the persisted provider state otherwise untouched.
     */
    private static SandboxSessionStateEnvelope reboundEnvelope(
        SandboxSessionState restored, SandboxSessionStateEnvelope original
    ) {
        Map<String, Object> providerState = new LinkedHashMap<>(original.providerState());
        providerState.remove(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS);
        providerState.remove(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY);
        providerState.remove(PathGrantRebind.REDACTED_HOST_PATH_GRANT_PATHS_KEY);
        return new SandboxSessionStateEnvelope(
            original.version(),
            original.backendId(),
            original.environmentPreparationClient(),
            ManifestRecords.serialize(restored.manifest()).record(),
            restored.snapshot() != null ? restored.snapshot() : original.snapshot(),
            restored.snapshotFingerprint(),
            restored.snapshotFingerprintVersion(),
            restored.workspaceReady(),
            restored.exposedPorts(),
            providerState);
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
        Manifest manifest = SandboxSessionStateRehydration.rehydrate(
            client, state, requestedManifest, trustedManifest, false);

        SandboxSession live = sessionsByAgentKey.get(agentKey);
        if (client.requiresFreshCreationForOptions(state)) {
            // Options changed in a way that makes the persisted state unusable (a rotated endpoint, a
            // different home region). A live handle, if any, is discarded; without one there is nothing
            // to fall back to, and silently resuming stale state under new options is not an option.
            if (live != null) {
                detachSessionAliases(live);
                cleanupSession(live);
            }
            throw serializedOwnedSessionReplacementError();
        }
        if (live != null) {
            Manifest boundManifest = manifestsByAgentKey.get(agentKey);
            // Reuse is only safe while the handle still carries the authority the caller is resuming
            // under. On a mismatch the reference discards the handle and resumes from the persisted
            // state instead of failing the turn, so a reconfiguration can recover by rebuilding.
            boolean authorityMatches = boundManifest == null || manifest == null
                || LiveMountAuthority.liveMountCredentialAuthorityMatches(boundManifest, manifest);
            if (authorityMatches) {
                LiveMountAuthority.captureLiveMountCredentialAuthorityIfAbsent(manifest, null);
                currentAgentKey = agentKey;
                return live;
            }
            detachSessionAliases(live);
            cleanupSession(live);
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
        SandboxSession previous = sessionsByAgentKey.put(agentKey, session);
        if (previous != null && previous != session) {
            // The replaced session will never be started through this manager again; keeping its boot
            // record would pin it in memory for the rest of the run.
            startedSessions.remove(previous);
        }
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
                cleanupSession(session);
            } catch (RuntimeException error) {
                failures.put(agentKey, error);
            }
        }
        for (String agentKey : ownedSessionAgentKeys) {
            SandboxSession removed = sessionsByAgentKey.remove(agentKey);
            if (removed != null) {
                startedSessions.remove(removed);
            }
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
    /**
     * Ends one turn's sandbox work: plans the cleanup, closes what the plan targets, and then releases
     * everything this manager was holding for the turn. Mirrors {@code cleanup} in
     * {@code runtime/manager.ts}.
     *
     * <p>The bookkeeping runs even when a close fails, so a broken backend cannot pin this manager's
     * claims for the rest of the run. Kept handles are the one exception: when a close failed the
     * session maps stay intact, because the session may still be live and dropping the record would
     * lose the only way to close it later.</p>
     *
     * @return what was closed and what refused to close
     */
    public SandboxCleanupResult cleanup(boolean preserveOwnedSessions) {
        return cleanup(preserveOwnedSessions, null);
    }

    /** As {@link #cleanup(boolean)}, scoping preserved-session bookkeeping to {@code owner}. */
    public SandboxCleanupResult cleanup(boolean preserveOwnedSessions, Object owner) {
        if (sessionsByAgentKey.isEmpty() && preparedAgentCount() == 0
            && ownedSessionAgentKeys.isEmpty()) {
            // Nothing was ever started here, so there is no cleanup span to attribute work to.
            return runCleanup(preserveOwnedSessions, owner);
        }
        return SandboxSpans.withSandboxSpan("sandbox.cleanup", new LinkedHashMap<>(), span ->
            runCleanup(preserveOwnedSessions, owner));
    }

    private SandboxCleanupResult runCleanup(boolean preserveOwnedSessions, Object owner) {
        boolean[] closeFailed = new boolean[] {false};
        SandboxCleanupResult result;
        try {
            result = executeCleanupPlan(
                planCleanup(preserveOwnedSessions, owner),
                () -> closeFailed[0] = true,
                owner);
        } finally {
            // Identities are captured before the session maps are dropped: afterwards nothing could be
            // serialized, and the next turn would hand a preserved agent a second key.
            retainRunStateIdentitiesForPreservedSessions();
            releaseAgents();
            if (!closeFailed[0]) {
                sessionsByAgentKey.clear();
                sessionAgentNamesByKey.clear();
                ownedSessionAgentKeys.clear();
                manifestsByAgentKey.clear();
                startedSessions.clear();
            }
            clearPreparedAgents();
            currentAgentKey = null;
        }
        if (result.hasCloseErrors()) {
            // The reference reports close failures as an error even though the bookkeeping above still
            // ran: one failure is surfaced as itself, several are wrapped so none is lost.
            if (result.closeErrors().size() == 1) {
                throw result.closeErrors().values().iterator().next();
            }
            throw new io.agenticbox.sandbox.error.SandboxLifecycleError(
                "Failed to close one or more owned sandbox sessions.",
                Map.of("errors", List.copyOf(result.closeErrors().values())));
        }
        return result;
    }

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
        // With no live session this manager never ran the turn's sandbox: the only work left is on the
        // persisted state, where preserved entries may still be adoptable.
        if (sessionsByAgentKey.isEmpty()) {
            return planCleanupForSerializedStateOnly(preserveOwnedSessions, owner);
        }
        // The reference serializes here, before any session is closed, and stores the result on the
        // run state: closing first would leave nothing to describe and silently lose the resume point.
        if (runState != null) {
            SerializedSandboxState serialized = serializeState(preserveOwnedSessions, null, Set.of());
            runState = serialized == null
                ? SandboxRunStateSlot.clear(runState)
                : SandboxRunStateSlot.set(runState, serialized);
        }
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
     * Plans cleanup when this manager holds no live session. Mirrors
     * {@code planCleanupForSerializedStateOnly} in {@code runtime/manager.ts}: the state on the run may
     * still describe preserved sessions from an earlier turn, and those handles may still be alive in
     * the preserved registry. They are closed here (a rejected handle can never be reattached), and any
     * entry that survives is adopted so the caller can either keep it or close it deliberately.
     *
     * <p>Closing failures are surfaced rather than deferred: a preserved container that could not be
     * closed is a leak, and continuing would hide it.</p>
     */
    private SandboxCleanupPlan planCleanupForSerializedStateOnly(
        boolean preserveOwnedSessions, Object owner
    ) {
        SandboxCleanupPlan plan = preserveOwnedSessions
            ? new SandboxCleanupPlan(
                new SandboxCleanupPlan.CloseTarget.None(), false, false,
                SandboxCleanupPlan.SnapshotRetention.RETAIN, null)
            : new SandboxCleanupPlan(
                new SandboxCleanupPlan.CloseTarget.All(), true, false,
                SandboxCleanupPlan.SnapshotRetention.DELETE, null);

        SerializedSandboxState sandboxState = runState == null
            ? null : SandboxRunStateSlot.get(runState).orElse(null);
        boolean hasPreserved = sandboxState != null && sandboxState.hasPreservedOwnedSessions();
        boolean hasRejected = !SandboxLivePreservedSessions.rejectedEntries(owner).isEmpty();

        if ((hasPreserved || hasRejected) && !preserveOwnedSessions) {
            LivePreservedCloseResult closed = closeLivePreservedOwnedSessions(owner, false);
            if (!closed.closedAgentKeys().isEmpty() && sandboxState != null) {
                sandboxState = sandboxState
                    .withoutSessions(closed.closedAgentKeys(), true).orElse(null);
                writeRunStateSandbox(sandboxState);
            }
            if (closed.closeErrors().size() == 1) {
                throw closed.closeErrors().values().iterator().next();
            }
            if (closed.closeErrors().size() > 1) {
                throw new SandboxLifecycleError(
                    "Failed to close one or more live preserved owned sandbox sessions.",
                    Map.of("errors", List.copyOf(closed.closeErrors().values())));
            }

            if (sandboxState != null && sandboxState.hasPreservedOwnedSessions()) {
                try {
                    adoptPreservedOwnedSessions(owner, sandboxState, null);
                    if (!ownedSessionAgentKeys.isEmpty()) {
                        // The adopted handles are live again, and this plan closes them, so the state
                        // they described must not be kept as if it still pointed at them.
                        writeRunStateSandbox(null);
                        plan = new SandboxCleanupPlan(
                            new SandboxCleanupPlan.CloseTarget.All(), true, false,
                            SandboxCleanupPlan.SnapshotRetention.DELETE, null);
                    } else {
                        plan = new SandboxCleanupPlan(
                            new SandboxCleanupPlan.CloseTarget.None(), false, false,
                            SandboxCleanupPlan.SnapshotRetention.RETAIN, null);
                    }
                } catch (RuntimeException error) {
                    plan = new SandboxCleanupPlan(
                        plan.closeTarget(), plan.forgetLivePreservedSessions(),
                        plan.removeFreshCreationSessionsFromSandboxState(), plan.snapshotRetention(),
                        error);
                }
            } else if (!closed.closedAgentKeys().isEmpty()) {
                writeRunStateSandbox(null);
            }
        } else if (!hasPreserved) {
            writeRunStateSandbox(null);
            SandboxLivePreservedSessions.forget(owner);
        }
        return plan;
    }

    /** Writes (or clears) the sandbox slot, so the caller's run state matches what was planned. */
    private void writeRunStateSandbox(SerializedSandboxState state) {
        if (runState == null) {
            return;
        }
        runState = state == null ? SandboxRunStateSlot.clear(runState) : SandboxRunStateSlot.set(runState, state);
    }

    /**
     * Executes the planned closes. Close failures do not stop the loop and do not leave the registry
     * claiming sessions that no longer exist: every targeted key is removed, and failures come back in
     * the result for the caller to report.
     */
    public SandboxCleanupResult executeCleanupPlan(SandboxCleanupPlan plan) {
        return executeCleanupPlan(plan, null);
    }

    /**
     * Same as {@link #executeCleanupPlan(SandboxCleanupPlan)} but reports each close failure to
     * {@code onCloseError} as it happens, which is how the reference decides to keep its handles.
     */
    public SandboxCleanupResult executeCleanupPlan(
        SandboxCleanupPlan plan, Runnable onCloseError
    ) {
        return executeCleanupPlan(plan, onCloseError, null);
    }

    /**
     * As above, but also maintenance of the preserved-session registry owned by {@code owner}: a
     * session being closed is rejected first and forgotten after it closed, exactly as the reference
     * does around {@code cleanupSandboxSession}.
     */
    public SandboxCleanupResult executeCleanupPlan(
        SandboxCleanupPlan plan, Runnable onCloseError, Object owner
    ) {
        SandboxCleanupPlan effective = plan == null ? planCleanup(false) : plan;
        Set<String> targets = new LinkedHashSet<>();
        if (effective.closeTarget() instanceof SandboxCleanupPlan.CloseTarget.All) {
            targets.addAll(ownedSessionAgentKeys);
        } else if (effective.closeTarget() instanceof SandboxCleanupPlan.CloseTarget.Keys keys) {
            targets.addAll(keys.agentKeys());
        }

        Set<String> closed = new LinkedHashSet<>();
        Map<String, RuntimeException> failures = new LinkedHashMap<>();
        // One session can be registered under several agent keys; it must be shut down once, and the
        // outcome then applies to every key that pointed at it.
        Map<SandboxSession, List<String>> sessionsToClose = new java.util.IdentityHashMap<>();
        Map<SandboxSession, String> nameBySession = new java.util.IdentityHashMap<>();
        for (String agentKey : targets) {
            SandboxSession session = sessionsByAgentKey.get(agentKey);
            if (session == null) {
                continue;
            }
            sessionsToClose.computeIfAbsent(session, ignored -> new ArrayList<String>()).add(agentKey);
            nameBySession.putIfAbsent(session, sessionAgentNamesByKey.get(agentKey));
        }
        if (!sessionsToClose.isEmpty()) {
            Map<String, Object> cleanupData = new LinkedHashMap<>();
            cleanupData.put("session_count", sessionsToClose.size());
            SandboxSpans.withSandboxSpan("sandbox.cleanup_sessions", cleanupData, span -> {
                for (Map.Entry<SandboxSession, List<String>> entry : sessionsToClose.entrySet()) {
                    SandboxSession session = entry.getKey();
                    List<String> agentKeys = entry.getValue();
                    Map<String, Object> shutdownData = new LinkedHashMap<>();
                    shutdownData.put("agent_name", nameBySession.get(session));
                    SandboxSpans.withSandboxSpan("sandbox.shutdown", shutdownData, ignored -> {
                        if (owner != null) {
                            SandboxLivePreservedSessions.rejectHandle(owner, session);
                        }
                        try {
                            cleanupSession(session);
                            closed.addAll(agentKeys);
                            if (owner != null) {
                                SandboxLivePreservedSessions.forgetHandle(owner, session);
                            }
                        } catch (RuntimeException error) {
                            for (String agentKey : agentKeys) {
                                failures.put(agentKey, error);
                            }
                            if (onCloseError != null) {
                                // The reference keeps its handles whenever a close failed: the session
                                // may still be live, and dropping the record would lose the only way
                                // to close it later.
                                onCloseError.run();
                            }
                        }
                        return null;
                    });
                }
                return null;
            });
        }

        boolean forgetAll = effective.closeTarget() instanceof SandboxCleanupPlan.CloseTarget.All;
        for (String agentKey : new LinkedHashSet<>(targets)) {
            if (failures.containsKey(agentKey)) {
                // A session whose close failed may still be live: forgetting it here would lose the
                // only way to close it, so the record survives and the caller keeps its handles.
                continue;
            }
            SandboxSession removed = sessionsByAgentKey.remove(agentKey);
            if (removed != null) {
                startedSessions.remove(removed);
            }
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

        if (effective.deferredError() != null) {
            // The reference raises this only after the plan has been carried out, so the caller sees
            // the failure without the cleanup itself being skipped.
            throw effective.deferredError();
        }
        return new SandboxCleanupResult(
            closed, failures, effective.snapshotRetention()
        );
    }

    /**
     * Serializes the active sandbox sessions into the persisted runtime state, mirroring
     * {@code serializeState} in the TS manager: one entry per agent key, each flagged as a live
     * session that may be reused, with owned sessions marked as preserved. The result is passed
     * through {@link SerializedSandboxState#sanitize()} before it is handed back, so mount
     * credentials never leak into persisted state.
     *
     * @return the state, or {@code null} when no session is current or the client cannot describe
     *     its sessions (the caller must then persist nothing rather than an empty state)
     */
    public SerializedSandboxState serializeState() {
        return serializeState((SerializedSandboxState) null, true, null, Set.of());
    }

    /** Serializes without carrying any previous state forward. */
    public SerializedSandboxState serializeState(
        boolean includeOwnedSessions,
        java.util.function.Function<String, Manifest> trustedManifestForAgentKey,
        Set<String> retainedPreservedOwnedSessionAgentKeys
    ) {
        return serializeState(
            null, includeOwnedSessions, trustedManifestForAgentKey, retainedPreservedOwnedSessionAgentKeys);
    }

    /**
     * Serializes the active sessions with control over owned-session persistence, mirroring the
     * options of {@code serializeSandboxRuntimeState}.
     *
     * <p>A live handle is only written as reusable when the client agrees it can be reused
     * ({@link SandboxClient#canReusePreservedOwnedSession}); any owned plan that says no makes every
     * owned alias of the same handle non-reusable, because they share one container. When the backend
     * also declares that a rejected handle cannot be rebuilt
     * ({@link SandboxClient#preservedOwnedSessionReuseRejectionRequiresFreshCreation}) the entry is
     * marked {@code requiresFreshCreation}, and that verdict is then propagated to every alias of the
     * same session — resuming one alias while another demands a fresh container would contradict
     * itself.</p>
     *
     * @param includeOwnedSessions false when owned sessions are being closed after serialization, so
     *     they must not be written as preserved (their state is only kept if the client can persist it)
     * @param trustedManifestForAgentKey manifest the caller trusts for a given agent key; consulted for
     *     client-prepared backends and for reused owned sessions
     * @param retainedPreservedOwnedSessionAgentKeys keys whose existing preserved entry must stay, even
     *     though their session is going away
     * @return the state, or {@code null} when no session is current or a client cannot describe one
     */
    public SerializedSandboxState serializeState(
        SerializedSandboxState previousState,
        boolean includeOwnedSessions,
        java.util.function.Function<String, Manifest> trustedManifestForAgentKey,
        Set<String> retainedPreservedOwnedSessionAgentKeys
    ) {
        if (currentAgentKey == null || !sessionsByAgentKey.containsKey(currentAgentKey)) {
            return null;
        }
        Set<String> retained = retainedPreservedOwnedSessionAgentKeys == null
            ? Set.of() : retainedPreservedOwnedSessionAgentKeys;

        // Start from the previous entries, so a handoff agent that this turn never touched keeps its
        // sandbox session in the persisted state instead of losing it on the next write.
        Map<String, SerializedSessionEntry> entries = previousState == null
            ? new LinkedHashMap<>()
            : new LinkedHashMap<>(previousState.previousSessionsByAgent(backendId()));
        dropLegacySessionEntries(entries);
        if (!includeOwnedSessions) {
            dropPreservedOwnedSessionEntries(entries, retained);
        }
        Map<SandboxSession, java.util.List<String>> agentKeysBySession = new LinkedHashMap<>();
        for (Map.Entry<String, SandboxSession> item : sessionsByAgentKey.entrySet()) {
            agentKeysBySession.computeIfAbsent(item.getValue(), key -> new java.util.ArrayList<>())
                .add(item.getKey());
        }

        // Per session: decide reuse once, because every alias drives the same container.
        Map<SandboxSession, Boolean> reuseBySession = new LinkedHashMap<>();
        Map<SandboxSession, SandboxSessionStateEnvelope> envelopeBySession = new LinkedHashMap<>();
        Set<String> skippedAgentKeys = new LinkedHashSet<>();
        boolean ownedReuseRejected =
            client.preservedOwnedSessionReuseRejectionRequiresFreshCreation();
        for (Map.Entry<SandboxSession, java.util.List<String>> group : agentKeysBySession.entrySet()) {
            SandboxSession session = group.getKey();
            SandboxSessionStateEnvelope envelope = envelopeFor(session, group.getValue().get(0));
            if (envelope == null) {
                return null;
            }
            envelopeBySession.put(session, envelope);
            if (includeOwnedSessions && session instanceof SandboxSessionStateProvider provider
                && SandboxStateAccess.isUnsafe(provider.stateEnvelope())) {
                // A state whose privileged transition failed must never be persisted as reusable.
                reuseBySession.put(session, Boolean.FALSE);
                continue;
            }
            boolean reuse = true;
            List<Manifest> trustedManifests = new ArrayList<>();
            for (String agentKey : group.getValue()) {
                boolean owned = ownedSessionAgentKeys.contains(agentKey);
                if (owned && !includeOwnedSessions
                    && !client.canPersistOwnedSessionState(envelopeOf(session, envelope))) {
                    skippedAgentKeys.add(agentKey);
                    continue;
                }
                if (owned && includeOwnedSessions) {
                    Manifest trusted = trustedManifestForAgentKey == null
                        ? manifestsByAgentKey.get(agentKey)
                        : trustedManifestForAgentKey.apply(agentKey);
                    trustedManifests.add(trusted);
                    if (!client.canReusePreservedOwnedSession(envelopeOf(session, envelope), trusted)) {
                        reuse = false;
                    }
                }
            }
            // A client-prepared backend resolves its own environment, so the trusted manifest — not the
            // session's own copy — is the authority source. Aliases of one container that disagree about
            // it cannot all be described by a single entry, so none of them may claim the live handle.
            if (client.preparesEnvironment() && trustedManifests.size() > 1
                && trustedManifests.get(0) != null) {
                Manifest firstTrusted = trustedManifests.get(0);
                Manifest sessionManifest = ManifestRecords.deserialize(envelope.manifest());
                for (int index = 1; index < trustedManifests.size(); index++) {
                    Manifest other = trustedManifests.get(index);
                    if (other != null && !ResumeManifestVerifier.clientPreparedManifestAuthoritiesMatch(
                            sessionManifest, firstTrusted, other)) {
                        reuse = false;
                        break;
                    }
                }
            }
            reuseBySession.put(session, reuse);
        }

        for (Map.Entry<SandboxSession, java.util.List<String>> group : agentKeysBySession.entrySet()) {
            SandboxSession session = group.getKey();
            SandboxSessionStateEnvelope envelope = envelopeBySession.get(session);
            boolean reuse = Boolean.TRUE.equals(reuseBySession.get(session));
            for (String agentKey : group.getValue()) {
                if (skippedAgentKeys.contains(agentKey)) {
                    continue;
                }
                boolean owned = ownedSessionAgentKeys.contains(agentKey);
                boolean preserved = owned && includeOwnedSessions;
                boolean requiresFreshCreation = preserved && !reuse && ownedReuseRejected;
                entries.put(agentKey, new SerializedSessionEntry(
                    backendId(),
                    agentKey,
                    sessionAgentNamesByKey.getOrDefault(agentKey, agentKey),
                    envelope,
                    preserved,
                    reuse,
                    requiresFreshCreation
                ));
            }
        }

        // Entries the caller asked to keep stay preserved but are no longer reusable: their session is
        // being released, so the next turn has to resume them from the persisted state instead.
        for (String agentKey : retained) {
            SerializedSessionEntry entry = entries.get(agentKey);
            if (entry == null) {
                continue;
            }
            entries.put(agentKey, new SerializedSessionEntry(
                entry.backendId(), entry.currentAgentKey(), entry.currentAgentName(),
                entry.sessionState(), true, false, entry.requiresFreshCreation()));
        }

        normalizeSharedOwnedSessionFreshCreation(entries);
        if (!entries.containsKey(currentAgentKey)) {
            return null;
        }
        SandboxSessionStateEnvelope currentEnvelope = entries.get(currentAgentKey).sessionState();
        return new SerializedSandboxState(
            backendId(),
            currentAgentKey,
            sessionAgentNamesByKey.getOrDefault(currentAgentKey, currentAgentKey),
            currentEnvelope,
            entries
        ).sanitize();
    }

    /**
     * Drops entries written by a format this runtime no longer reuses, mirroring
     * {@code dropLegacySessionEntries}: version 5 is the released redacted format and, like the current
     * version, still describes a resumable session. Anything older has a topology this runtime cannot
     * trust, so the entry is dropped and the agent starts fresh.
     */
    private static void dropLegacySessionEntries(Map<String, SerializedSessionEntry> entries) {
        entries.entrySet().removeIf(item -> {
            int version = item.getValue().sessionState().version();
            return version != 5 && version != io.agenticbox.sandbox.session.SandboxSessionStateVersions.CURRENT;
        });
    }

    /**
     * Drops preserved owned entries the caller did not ask to retain, mirroring
     * {@code dropPreservedOwnedSessionEntries}: when owned sessions are being released, an entry for
     * them would promise a session that no longer exists.
     */
    private static void dropPreservedOwnedSessionEntries(
        Map<String, SerializedSessionEntry> entries, Set<String> retainedAgentKeys
    ) {
        entries.entrySet().removeIf(item ->
            item.getValue().preservedOwnedSession() && !retainedAgentKeys.contains(item.getKey()));
    }

    /**
     * Propagates a fresh-creation verdict across every alias of one session, mirroring
     * {@code normalizeSharedOwnedSessionFreshCreation}. Two agent keys pointing at the same container
     * cannot disagree about whether it may be reused.
     */
    private void normalizeSharedOwnedSessionFreshCreation(Map<String, SerializedSessionEntry> entries) {
        Map<SandboxSession, java.util.List<String>> aliases = new LinkedHashMap<>();
        for (Map.Entry<String, SandboxSession> item : sessionsByAgentKey.entrySet()) {
            SerializedSessionEntry entry = entries.get(item.getKey());
            if (entry == null || !entry.preservedOwnedSession()
                || !ownedSessionAgentKeys.contains(item.getKey())) {
                continue;
            }
            aliases.computeIfAbsent(item.getValue(), key -> new java.util.ArrayList<>())
                .add(item.getKey());
        }
        for (java.util.List<String> agentKeys : aliases.values()) {
            boolean anyRequiresFresh = agentKeys.stream()
                .map(entries::get)
                .anyMatch(entry -> entry != null && entry.requiresFreshCreation());
            if (!anyRequiresFresh) {
                continue;
            }
            for (String agentKey : agentKeys) {
                SerializedSessionEntry entry = entries.get(agentKey);
                if (entry == null) {
                    continue;
                }
                entries.put(agentKey, new SerializedSessionEntry(
                    entry.backendId(), entry.currentAgentKey(), entry.currentAgentName(),
                    entry.sessionState(), true, false, true));
            }
        }
    }

    private SandboxSessionStateEnvelope envelopeFor(SandboxSession session, String agentKey) {
        return session instanceof SandboxSessionStateProvider provider
            ? provider.stateEnvelope()
            : client.stateEnvelope(session, manifestsByAgentKey.get(agentKey));
    }

    private static SandboxSessionStateEnvelope envelopeOf(
        SandboxSession session, SandboxSessionStateEnvelope resolved
    ) {
        return session instanceof SandboxSessionStateProvider provider
            ? provider.stateEnvelope()
            : resolved;
    }

    /**
     * Re-adopts the sessions a previous turn preserved, mirroring {@code adoptPreservedOwnedSessions}
     * in {@code runtime/manager.ts}.
     *
     * <p>Three outcomes per preserved entry, in the order the TS manager tries them: a live handle
     * remembered under {@code owner} is reused when its reuse was not rejected; otherwise the entry is
     * resumed through the client; otherwise the entry is skipped because it demands fresh creation or
     * carries non-restorable mount authority. Skipping is deliberate — resuming such an entry would
     * silently run without the credentials it was created with.
     *
     * @param owner token the live preserved registry was populated under
     * @param state the state produced by {@link #serializeState()} on the earlier turn
     * @param trustedManifest manifest the caller trusts now; null leaves the persisted topology alone
     * @return which entries were adopted and which were skipped, plus per-entry failures
     */
    public PreservedAdoption adoptPreservedOwnedSessions(
        Object owner, SerializedSandboxState state, Manifest trustedManifest
    ) {
        if (state == null) {
            return new PreservedAdoption(Map.of(), Map.of(), List.of());
        }
        if (!backendId().equals(state.backendId())) {
            throw new UserError(
                "RunState sandbox backend does not match the configured sandbox client.", null);
        }

        Map<String, String> adopted = new LinkedHashMap<>();
        Map<String, String> skipped = new LinkedHashMap<>();
        List<RuntimeException> failures = new java.util.ArrayList<>();

        for (Map.Entry<String, SerializedSessionEntry> item : state.sessionsByAgent().entrySet()) {
            String agentKey = item.getKey();
            SerializedSessionEntry entry = item.getValue();
            if (!entry.preservedOwnedSession() || sessionsByAgentKey.containsKey(agentKey)) {
                continue;
            }
            Optional<SandboxLivePreservedSessions.Entry> live =
                SandboxLivePreservedSessions.livePreservedSession(
                    owner, backendId(), agentKey, entry);
            if (live.isPresent() && !live.get().reuseRejected()) {
                // A live handle is not automatically good: it still runs with the credentials it was
                // created under, so it has to pass the same authority revalidation a resume would.
                Optional<LiveReuseDecision> decision = inspectLivePreservedOwnedSessionReuse(
                    owner, agentKey, entry, manifestsByAgentKey.get(agentKey), trustedManifest, false);
                if (decision.isPresent() && !decision.get().reusable()) {
                    skipped.put(agentKey, decision.get().mountAuthorityChanged()
                        ? "live-mount-authority-changed" : "live-reuse-rejected");
                    if (decision.get().mountAuthorityChanged()) {
                        discardLiveSessionWithChangedMountAuthority(owner, decision.get(), state);
                    }
                    continue;
                }
                registerSession(
                    agentKey, entry.currentAgentName(), live.get().session(), true);
                if (trustedManifest != null) {
                    manifestsByAgentKey.put(agentKey, trustedManifest);
                }
                adopted.put(agentKey, "live");
                continue;
            }
            if (live.isPresent()) {
                // A rejected handle stays registered so cleanup closes it instead of leaking it.
                skipped.put(agentKey, "live-reuse-rejected");
                continue;
            }
            if (entry.requiresFreshCreation() && client.preservedOwnedSessionReuseRejectionRequiresFreshCreation()) {
                // The backend says a handle it rejected cannot be rebuilt from its own state either, so
                // the caller has to create a brand new session through the normal path.
                skipped.put(agentKey, "rejection-requires-fresh-creation");
                continue;
            }
            if (entry.requiresFreshCreation()) {
                skipped.put(agentKey, "fresh-creation-required");
                continue;
            }
            if (Boolean.TRUE.equals(entry.sessionState().providerState()
                .get(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY))) {
                skipped.put(agentKey, "non-resumable-mount-authority");
                continue;
            }
            if (SandboxSessionStateAssertions.entryHasInContainerMounts(entry)) {
                // The old helper ran inside the previous sandbox, so that state cannot be carried over.
                skipped.put(agentKey, "in-container-mounts");
                continue;
            }
            if (trustedManifest != null && MountSecurity.manifestHasInContainerMounts(trustedManifest)) {
                skipped.put(agentKey, "trusted-manifest-in-container-mounts");
                continue;
            }
            try {
                SandboxSessionStateAssertions.assertEnvelope(client, entry.sessionState());
                resumeSession(agentKey, entry.currentAgentName(), entry.sessionState(), trustedManifest);
                adopted.put(agentKey, "resumed");
            } catch (RuntimeException error) {
                failures.add(error);
                skipped.put(agentKey, "resume-failed");
            }
        }

        return new PreservedAdoption(adopted, skipped, failures);
    }

    /**
     * Outcome of {@link #adoptPreservedOwnedSessions}.
     *
     * @param adoptedAgentKeys agent key to how it was reattached ({@code live} or {@code resumed})
     * @param skippedAgentKeys agent key to why it was left alone
     * @param failures resume failures; the entry is also listed as skipped
     */
    public record PreservedAdoption(
        Map<String, String> adoptedAgentKeys,
        Map<String, String> skippedAgentKeys,
        List<RuntimeException> failures
    ) {

        public PreservedAdoption {
            adoptedAgentKeys = adoptedAgentKeys == null ? Map.of() : Map.copyOf(adoptedAgentKeys);
            skippedAgentKeys = skippedAgentKeys == null ? Map.of() : Map.copyOf(skippedAgentKeys);
            failures = failures == null ? List.of() : List.copyOf(failures);
        }

        public Set<String> adopted() {
            return adoptedAgentKeys.keySet();
        }

        public Set<String> skipped() {
            return skippedAgentKeys.keySet();
        }
    }

    /**
     * Runs the pre-stop phase that has to happen before any session is released. Mirrors
     * {@code runPreStopHooksBeforeRelease} in {@code runtime/manager.ts}:
     *
     * <ul>
     *   <li>sessions this manager does not own are closed by the client, so they get the full
     *       pre-stop now, while they are still reachable;</li>
     *   <li>owned sessions whose client can serialize them survive the turn, so they get the hooks
     *       only — the close lifecycle runs their full pre-stop later, and running it twice would
     *       flush memory twice;</li>
     *   <li>owned sessions no client can serialize simply wait for their close lifecycle.</li>
     * </ul>
     *
     * <p>Without this phase a preserved session would keep its memory rollouts buffered: nothing else
     * calls the hook, because cleanup closes nothing it preserves.
     *
     * @return which sessions were pre-stopped or hook-flushed, plus per-agent-key failures
     */
    public PreStopRelease runPreStopHooksBeforeRelease() {
        Map<String, SandboxSession> sessions = new LinkedHashMap<>(sessionsByAgentKey);
        Set<String> preStopped = new LinkedHashSet<>();
        Set<String> hooks = new LinkedHashSet<>();
        Map<String, RuntimeException> failures = new LinkedHashMap<>();
        // Sessions are deduped by identity: several agent keys may share one session, and its pre-stop
        // must run once, not once per key.
        Set<SandboxSession> preStoppedSessions = java.util.Collections.newSetFromMap(
            new java.util.IdentityHashMap<>());

        for (Map.Entry<String, SandboxSession> entry : sessions.entrySet()) {
            if (ownedSessionAgentKeys.contains(entry.getKey())) {
                continue;
            }
            if (preStoppedSessions.contains(entry.getValue())) {
                preStopped.add(entry.getKey());
                continue;
            }
            try {
                SessionLifecycle.runPreStop(
                    entry.getValue(), SandboxSessionLifecycle.LifecycleOptions.cleanup());
                preStoppedSessions.add(entry.getValue());
                preStopped.add(entry.getKey());
            } catch (Exception error) {
                failures.put(entry.getKey(), asRuntime(error));
            }
        }
        boolean hooksRunAtClose = true;
        for (Map.Entry<String, SandboxSession> entry : sessions.entrySet()) {
            String agentKey = entry.getKey();
            if (!ownedSessionAgentKeys.contains(agentKey)) {
                continue;
            }
            boolean serializable = client.canSerializeSessionState()
                || entry.getValue() instanceof SandboxSessionStateProvider;
            if (!serializable) {
                continue;
            }
            if (preStoppedSessions.contains(entry.getValue())) {
                // Its hooks already ran as part of pre-stop; running them again would double-flush.
                continue;
            }
            hooksRunAtClose = false;
            try {
                SessionLifecycle.runPreStopHooks(entry.getValue());
                hooks.add(agentKey);
            } catch (Exception error) {
                failures.put(agentKey, asRuntime(error));
            }
        }
        return new PreStopRelease(preStopped, hooks, failures, hooksRunAtClose);
    }

    private static RuntimeException asRuntime(Exception error) {
        return error instanceof RuntimeException runtime ? runtime : new RuntimeException(error.getMessage(), error);
    }

    /**
     * Outcome of {@link #runPreStopHooksBeforeRelease}.
     *
     * @param preStoppedAgentKeys non-owned sessions that ran their full pre-stop
     * @param flushedAgentKeys owned sessions whose hooks ran so they could survive the turn
     * @param failures per-agent-key failures; a failure does not stop the remaining sessions
     * @param ownedHooksDeferredToClose true when at least one owned session kept its hooks for the
     *     close lifecycle
     */
    public record PreStopRelease(
        Set<String> preStoppedAgentKeys,
        Set<String> flushedAgentKeys,
        Map<String, RuntimeException> failures,
        boolean ownedHooksDeferredToClose
    ) {

        public PreStopRelease {
            preStoppedAgentKeys =
                preStoppedAgentKeys == null ? Set.of() : Set.copyOf(preStoppedAgentKeys);
            flushedAgentKeys = flushedAgentKeys == null ? Set.of() : Set.copyOf(flushedAgentKeys);
            failures = failures == null ? Map.of() : Map.copyOf(failures);
        }
    }

    /**
     * Claims {@code agentIdentity} for this run, mirroring {@code acquireAgent} in the TS manager: the
     * claim is idempotent inside one manager, while a second manager touching the same agent identity
     * is refused by {@link SandboxAgentKeyRegistry#acquire(Object, String)} because two runs would
     * share one sandbox session.
     *
     * @return the identity id assigned to the agent
     */
    public int acquireAgent(Object agentIdentity, String agentName) {
        int agentId = SandboxAgentKeyRegistry.objectId(agentIdentity);
        if (acquiredAgents.containsKey(agentIdentity)) {
            return agentId;
        }
        try {
            SandboxAgentKeyRegistry.acquire(agentIdentity, agentName);
        } catch (IllegalStateException conflict) {
            throw new io.agenticbox.error.UserError(conflict.getMessage(), conflict);
        }
        acquiredAgents.put(agentIdentity, agentId);
        return agentId;
    }

    /** Mirrors {@code releaseAgents}: releases every agent claimed by this manager and forgets them. */
    public void releaseAgents() {
        SandboxAgentKeyRegistry.releaseAll(acquiredAgents.keySet());
        acquiredAgents.clear();
    }

    /** Agents this manager currently holds a claim on, in claim order. */
    public java.util.Set<Object> acquiredAgentIdentities() {
        synchronized (acquiredAgents) {
            return new java.util.LinkedHashSet<>(acquiredAgents.keySet());
        }
    }

    /** Mirrors {@code getPreparedAgent}: reuses a prepared instance when the triple still matches. */
    @SuppressWarnings("unchecked")
    public <T> Optional<T> preparedAgent(Object agentIdentity, Object session, String manifestSignature) {
        return (Optional<T>) preparedAgents.get(agentIdentity, session, manifestSignature);
    }

    /** Reuses a prepared instance whose signature is derived from {@code manifest}. */
    public <T> Optional<T> preparedAgent(Object agentIdentity, Object session, Manifest manifest) {
        return preparedAgent(agentIdentity, session, SandboxManifestSignature.of(manifest));
    }

    /** Records a freshly prepared instance for (agent identity, session, manifest signature). */
    public void rememberPreparedAgent(
        Object agentIdentity, Object session, Manifest manifest, Object prepared
    ) {
        preparedAgents.put(agentIdentity, session, SandboxManifestSignature.of(manifest), prepared);
    }

    /** Drops every prepared instance, mirroring the {@code preparedAgents.clear()} in cleanup. */
    public void clearPreparedAgents() {
        preparedAgents.clear();
    }

    /** Run state this manager is bound to, if any. */
    public java.util.Optional<io.agenticbox.state.RunState> runState() {
        return java.util.Optional.ofNullable(runState);
    }

    /** Agent index inherited from the run state's identity registry (empty unless one was stored). */
    public Map<String, Object> agentsByKey() {
        return Map.copyOf(agentsByKey);
    }

    /**
     * Writes the serialized sandbox state into the bound run state, mirroring
     * {@code setSerializedSandboxState(state, serializedState)} in the TS cleanup path. A state with no
     * current session clears the slot instead of leaving a stale one behind.
     *
     * @return the updated run state, or the bound one unchanged when the manager has none
     */
    public io.agenticbox.state.RunState serializeStateIntoRunState() {
        if (runState == null) {
            throw new IllegalStateException("This manager is not bound to a run state.");
        }
        SerializedSandboxState serialized = serializeState();
        runState = serialized == null
            ? SandboxRunStateSlot.clear(runState)
            : SandboxRunStateSlot.set(runState, serialized);
        return runState;
    }

    /** Drops the bound run state's sandbox slot, mirroring the reference's {@code state._sandbox = undefined}. */
    public io.agenticbox.state.RunState clearRunStateSandbox() {
        if (runState == null) {
            throw new IllegalStateException("This manager is not bound to a run state.");
        }
        runState = SandboxRunStateSlot.clear(runState);
        return runState;
    }

    /**
     * Keeps the identity registry for the bound run state when the cleanup left preserved sessions
     * behind, and drops it otherwise, mirroring the {@code finally} block of the reference's
     * {@code cleanup}: a preserved session is only resumable if the next turn knows the same key.
     */
    public void retainRunStateIdentitiesForPreservedSessions() {
        if (runState == null) {
            return;
        }
        // Read the slot that was written while the sessions were still alive: by now the owned ones
        // are closed and nothing could be serialized any more.
        java.util.Optional<SerializedSandboxState> stored = SandboxRunStateSlot.get(runState);
        if (stored.isPresent() && stored.get().hasPreservedOwnedSessions()) {
            // Every key this manager handed out survives, not only the agents claimed for this turn:
            // the next turn must not re-issue a key some other agent still owns.
            Map<Integer, String> keys = new LinkedHashMap<>();
            Set<String> knownKeys = new LinkedHashSet<>(allocatedKeys);
            knownKeys.addAll(sessionsByAgentKey.keySet());
            for (String agentKey : knownKeys) {
                keys.put(SandboxAgentKeyRegistry.objectId(agentKey), agentKey);
            }
            Map<String, Object> index = new LinkedHashMap<>(agentsByKey);
            if (currentAgentKey != null) {
                for (Map.Entry<String, SandboxSession> entry : sessionsByAgentKey.entrySet()) {
                    index.putIfAbsent(entry.getKey(), entry.getValue());
                }
            }
            SandboxRunStateIdentities.set(runState, new SandboxRunStateIdentities.Registry(keys, index));
        } else {
            SandboxRunStateIdentities.clear(runState);
        }
    }

    /** Number of cached prepared instances, for diagnostics. */
    public int preparedAgentCount() {
        return preparedAgents.size();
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
        // Mirrors the reference's {@code sandbox.prepare_agent} span: the whole preparation is
        // attributed to one agent, so a slow boot or workspace check is traceable.
        Map<String, Object> spanData = new LinkedHashMap<>();
        spanData.put("agent_name", agentName);
        return SandboxSpans.withSandboxSpan("sandbox.prepare_agent", spanData, span ->
            prepareAgentForKey(agentKey, agentName, manifest, runAs, capabilities, input));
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
        SandboxSession providedSession = runConfig == null ? null : runConfig.session();
        SandboxSession session = providedSession == null
            ? ensureSession(agentKey, agentName, manifest)
            : ensureSession(agentKey, agentName, manifest, providedSession);
        // Startable sessions are booted lazily here, once each: a session adopted or resumed by
        // another agent must not be booted twice.
        // A session created or resumed by ensureSession has already been booted under its own reason;
        // this call only matters for a session adopted from elsewhere, which the reference would have
        // started through ensureSession before preparing the agent.
        ensureSessionStarted(session, agentName, "agent-preparation", true);

        List<SandboxCapability> bound = capabilities == null ? List.of() : List.copyOf(capabilities);
        SandboxWorkspaceScope scope = workspaceScopeOf(bound);
        if (scope == null) {
            // No configured workspace cwd. The reference then performs no probe at all; with no
            // sandboxConfig.cwd in the JVM the manifest root stands in as the directory that must exist.
            ensureWorkspaceScopeAccessible(session, manifest, runAs);
        } else {
            ensureWorkspaceScopeAccessible(session, scope, manifest, runAs);
        }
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
     * Queues the finished turn for memory generation when the prepared agent carries a memory
     * capability with {@code generate} enabled. Mirrors {@code enqueueMemoryGeneration} in
     * {@code runtime/manager.ts}: a failure here is logged and swallowed, because losing a rollout is
     * better than failing the turn.
     */
    public void enqueueMemoryGeneration(
        SandboxPreparedAgent.SandboxMemoryBinding activeMemory,
        SandboxMemoryRollouts.RolloutSource source,
        String conversationId,
        String sdkSessionId,
        String groupId,
        SandboxMemoryPhaseRunner runner,
        Object tracingParent
    ) {
        if (activeMemory == null) {
            return;
        }
        SandboxCapability bound = activeMemory.capability();
        Capability underlying = bound == null ? null : bound.capability();
        if (!(underlying instanceof MemoryCapability memory) || memory.generate() == null) {
            return;
        }
        try {
            SandboxSession session = activeMemory.session();
            String runAs = activeMemory.runAs();
            SandboxMemoryGenerationManager manager = SandboxMemoryGenerationManager.getOrCreate(
                session,
                memory.layout(),
                memory.generate(),
                runAs,
                runner,
                new SandboxMemoryStorage(session, memory.store(), runAs),
                memory.store());
            manager.enqueueState(source, conversationId, sdkSessionId, groupId, null,
                tracingParent);
        } catch (RuntimeException error) {
            SensitiveLogging.logModelAndToolActionWarning(
                Loggers.getLogger("openai-agents:sandbox"),
                "Failed to enqueue sandbox memory generation:", error);
        }
    }

    /**
     * Ends a sandbox run the way {@code finalizeSandboxRuntime} in {@code runner/sandbox.ts} does:
     * queue memory generation for the finished turn, then execute cleanup with the requested session
     * preservation, and finally close the agent span (only when the run was not interrupted, unless
     * the caller asks to finish it anyway) and reset the current span.
     *
     * <p>Disposing run-scoped computers is the one step without a JVM counterpart: this port keeps no
     * computer registry on a run context, so there is nothing to dispose.
     *
     * @return the cleanup outcome, including any per-agent close failures
     */
    public SandboxCleanupResult finalizeRuntime(SandboxRuntimeFinalizeArgs args) {
        SandboxRuntimeFinalizeArgs options =
            args == null ? SandboxRuntimeFinalizeArgs.builder().build() : args;

        enqueueMemoryGeneration(
            options.activeMemory(),
            options.memorySource(),
            options.conversationId(),
            options.sdkSessionId(),
            options.groupId(),
            options.memoryRunner(),
            options.tracingParent()
        );

        try {
            PreStopRelease release = runPreStopHooksBeforeRelease();
            SandboxCleanupResult result =
                executeCleanupPlan(planCleanup(options.preserveSessionsForInterruption()));
            if (release.failures().isEmpty()) {
                return result;
            }
            // Pre-stop failures are reported with the close failures: the sandboxes are still
            // released, and the caller sees which hooks to retry.
            Map<String, RuntimeException> merged = new LinkedHashMap<>(release.failures());
            result.closeErrors().forEach(merged::putIfAbsent);
            return new SandboxCleanupResult(
                result.closedAgentKeys(), merged, result.snapshotRetention());
        } finally {
            // The slot was written during cleanup planning, while the sessions were still describable.
            retainRunStateIdentitiesForPreservedSessions();
            releaseAgents();
            clearPreparedAgents();
            Object span = options.agentSpan();
            try {
                if (span instanceof io.agenticbox.tracing.Span<?> current
                    && (!options.preserveSessionsForInterruption()
                        || options.finishAgentSpanForInterruption())) {
                    current.end();
                }
            } finally {
                io.agenticbox.tracing.TracingContext.resetCurrentSpan();
            }
        }
    }

    /**
     * Cleans a session the way the reference's {@code cleanupSandboxSession} does: run pre-stop hooks
     * (memory generation flushes there), then stop/shutdown/delete, and {@code close()} only when the
     * backend implements none of those.
     */
    private static void cleanupSession(SandboxSession session) {
        try {
            SessionLifecycle.cleanup(session, SandboxSessionLifecycle.LifecycleOptions.cleanup());
        } catch (RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new RuntimeException(error.getMessage(), error);
        }
    }

    /**
     * Fails when the manifest root is not visible from inside the sandbox. A root that cannot be
     * reached would turn every later command into a confusing path error, so it is rejected here.
     */
    /**
     * Checks the configured workspace cwd, the way {@code ensureWorkspaceScopeAccessible} does in
     * {@code runtime/manager.ts}: a cwd that is not a directory in the session fails the turn with a
     * {@code UserError} before any capability runs there.
     */
    public void ensureWorkspaceScopeAccessible(
            SandboxSession session, SandboxWorkspaceScope scope, Manifest manifest, String runAs) {
        String cwd = absoluteWorkspaceCwd(scope, manifest);
        if (cwd == null) {
            ensureWorkspaceScopeAccessible(session, manifest, runAs);
            return;
        }
        if (!session.exists(cwd)) {
            throw new UserError(
                "Sandbox working directory \"" + cwd + "\" does not exist or is not accessible.");
        }
    }

    private static String absoluteWorkspaceCwd(SandboxWorkspaceScope scope, Manifest manifest) {
        if (scope == null || scope.cwd() == null) {
            return null;
        }
        String root = manifest == null ? null : manifest.root();
        return root == null ? scope.cwd() : scope.absoluteCwd(root);
    }

    private static SandboxWorkspaceScope workspaceScopeOf(List<SandboxCapability> capabilities) {
        for (SandboxCapability capability : capabilities) {
            Capability underlying = capability.capability();
            SandboxWorkspaceScope scope = underlying == null ? null : underlying.workspaceScope();
            if (scope != null && scope.cwd() != null) {
                return scope;
            }
        }
        return null;
    }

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
        // Several agent keys can point at one preserved session. It is a single container, so it is
        // rejected, detached and closed once, and the outcome is reported for every key that shared it.
        Map<SandboxSession, List<String>> keysBySession = new java.util.IdentityHashMap<>();
        List<SandboxSession> sessions = new ArrayList<>();
        for (SandboxLivePreservedSessions.Entry entry : targets) {
            List<String> keys = keysBySession.get(entry.session());
            if (keys == null) {
                keys = new ArrayList<>();
                keysBySession.put(entry.session(), keys);
                sessions.add(entry.session());
            }
            if (!keys.contains(entry.agentKey())) {
                keys.add(entry.agentKey());
            }
        }
        Set<String> closed = new LinkedHashSet<>();
        Map<String, RuntimeException> errors = new LinkedHashMap<>();
        for (SandboxSession session : sessions) {
            List<String> keys = keysBySession.get(session);
            SandboxLivePreservedSessions.rejectHandle(owner, session);
            detachSessionAliases(session);
            try {
                cleanupSession(session);
                SandboxLivePreservedSessions.forgetHandle(owner, session);
                closed.addAll(keys);
            } catch (RuntimeException error) {
                // One failure per session, as the reference reports it, attributed to its first key.
                errors.put(keys.get(0), error);
            }
        }
        if (!rejectedOnly) {
            SandboxLivePreservedSessions.forget(owner);
        }
        // A key whose session still has a live preserved handle was not actually closed (only the
        // rejected subset was targeted), so it must not be reported as closed.
        for (SandboxLivePreservedSessions.Entry entry : SandboxLivePreservedSessions.entries(owner)) {
            closed.remove(entry.agentKey());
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
        if (session != null) {
            startedSessions.remove(session);
        }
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


