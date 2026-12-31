package io.agenticbox.sandbox.memory;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.runtime.SandboxSpans;
import io.agenticbox.sandbox.runtime.SessionLifecycle;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Trace;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

/**
 * Owns memory generation for one session/layout pair. Mirrors
 * {@code SandboxMemoryGenerationManager} in {@code memory/generation.ts}:
 *
 * <ul>
 *   <li>rollouts are queued as they finish; nothing is generated until {@link #flush()};</li>
 *   <li>flush is single-flight and one-shot — after it runs the manager is stopped and unregistered;</li>
 *   <li>a failing rollout does not abort the batch, and phase two only runs when at least one rollout
 *       produced artifacts.</li>
 * </ul>
 *
 * <p>Phase execution is delegated to {@link SandboxMemoryPhaseRunner} and file access to
 * {@link SandboxMemoryStore}; the prompt rendering and agent wiring of {@code prompts.ts} are not
 * reproduced yet, so callers must supply a runner that does that work.
 */
public final class SandboxMemoryGenerationManager {

    private static final Map<SandboxSession, LinkedHashMap<String, Entry>> MANAGERS =
        new IdentityHashMap<>();

    private final SandboxSession session;
    private final SandboxMemoryLayout layout;
    private SandboxMemoryGenerateConfig config;
    private final String generationSignature;
    private SandboxMemoryPhaseRunner runner;
    private SandboxMemoryStore store;
    private MemoryStore backingStore;
    private String runAs;
    private final Set<String> pendingRolloutIds = new LinkedHashSet<>();
    private final Runnable unregisterPreStopHook;
    private boolean flushing;
    private boolean stopped;
    private List<Throwable> lastFlushFailures = List.of();

    private record Entry(SandboxMemoryGenerationManager manager, SandboxMemoryLayout layout,
                         String generationSignature) {}

    private SandboxMemoryGenerationManager(
        SandboxSession session,
        SandboxMemoryLayout layout,
        SandboxMemoryGenerateConfig config,
        String runAs,
        SandboxMemoryPhaseRunner runner,
        SandboxMemoryStore store,
        MemoryStore backingStore
    ) {
        this.session = session;
        this.layout = layout;
        this.config = config;
        this.generationSignature = config.signature();
        this.runAs = runAs;
        this.runner = runner;
        this.store = store;
        this.backingStore = backingStore;
        // Generation runs when the session is cleaned up, the same hook point the reference uses.
        this.unregisterPreStopHook = SessionLifecycle.register(session, this::flush);
    }

    /**
     * Returns the generation manager for this session and layout, creating it when absent. Refuses a
     * second, different generation config on the same layout, and refuses two layouts that would share
     * a directory — both are ways to corrupt memory that the TS runtime also rejects.
     */
    public static synchronized SandboxMemoryGenerationManager getOrCreate(
        SandboxSession session,
        SandboxMemoryLayout layout,
        SandboxMemoryGenerateConfig config,
        String runAs,
        SandboxMemoryPhaseRunner runner,
        SandboxMemoryStore store
    ) {
        return getOrCreate(session, layout, config, runAs, runner, store, null);
    }

    /**
     * Same as {@link #getOrCreate(SandboxSession, SandboxMemoryLayout, SandboxMemoryGenerateConfig,
     * String, SandboxMemoryPhaseRunner, SandboxMemoryStore)} but with the memory capability's backing
     * store, so queued rollout files are mirrored the way the reference's storage does.
     */
    public static synchronized SandboxMemoryGenerationManager getOrCreate(
        SandboxSession session,
        SandboxMemoryLayout layout,
        SandboxMemoryGenerateConfig config,
        String runAs,
        SandboxMemoryPhaseRunner runner,
        SandboxMemoryStore store,
        MemoryStore backingStore
    ) {
        if (session == null) {
            throw new IllegalArgumentException("memory generation requires a session");
        }
        if (config == null) {
            throw new UserError("SandboxMemoryGenerationManager requires Memory.generate to be enabled.");
        }
        SandboxMemoryLayout normalized = SandboxMemoryLayout.requireComplete(layout);
        LinkedHashMap<String, Entry> registry = MANAGERS.computeIfAbsent(session, key -> new LinkedHashMap<>());

        Entry existing = registry.get(normalized.key());
        if (existing != null) {
            if (!existing.generationSignature().equals(config.signature())) {
                throw new UserError(
                    "Sandbox session already has a different Memory generation config attached for this "
                        + "memory layout.");
            }
            if (existing.manager().isStopped()) {
                registry.remove(normalized.key());
            } else {
                existing.manager().updateRuntimeContext(runAs, runner, store, backingStore);
                return existing.manager();
            }
        }

        for (Entry entry : registry.values()) {
            if (entry.layout().memoriesDir().equals(normalized.memoriesDir())) {
                throw new UserError(
                    "Sandbox session already has a Memory generation capability for memoriesDir="
                        + normalized.memoriesDir()
                        + ". Use a different memoriesDir for isolated memories, or the same layout to "
                        + "share memory.");
            }
            if (entry.layout().sessionsDir().equals(normalized.sessionsDir())) {
                throw new UserError(
                    "Sandbox session already has a Memory generation capability for sessionsDir="
                        + normalized.sessionsDir()
                        + ". Use a different sessionsDir for isolated memories, or the same layout to "
                        + "share memory.");
            }
        }

        SandboxMemoryGenerationManager manager =
            new SandboxMemoryGenerationManager(session, normalized, config, runAs, runner, store, backingStore);
        registry.put(normalized.key(), new Entry(manager, normalized, manager.generationSignature));
        return manager;
    }

    /** Drops every remembered manager; only for tests that need a clean registry. */
    public static synchronized void resetRegistryForTests() {
        MANAGERS.clear();
    }

    public SandboxMemoryLayout layout() {
        return layout;
    }

    public synchronized boolean isStopped() {
        return stopped;
    }

    public synchronized Set<String> pendingRolloutIds() {
        return Set.copyOf(pendingRolloutIds);
    }

    /** Failures collected by the last flush, keyed by phase in the message. */
    public synchronized List<Throwable> lastFlushFailures() {
        return lastFlushFailures;
    }

    public synchronized void updateRuntimeContext(
        String runAs, SandboxMemoryPhaseRunner runner, SandboxMemoryStore store
    ) {
        updateRuntimeContext(runAs, runner, store, this.backingStore);
    }

    public synchronized void updateRuntimeContext(
        String runAs, SandboxMemoryPhaseRunner runner, SandboxMemoryStore store,
        MemoryStore backingStore
    ) {
        this.runAs = runAs;
        this.runner = runner;
        this.store = store;
        this.backingStore = backingStore;
    }

    public synchronized String runAs() {
        return runAs;
    }

    /** Queues a rollout for the next flush. No-op once stopped, matching the TS enqueue guard. */
    public synchronized void enqueueRollout(String rolloutId) {
        if (stopped) {
            return;
        }
        if (rolloutId == null || rolloutId.isBlank()) {
            throw new IllegalArgumentException("memory rollout id must not be blank");
        }
        pendingRolloutIds.add(rolloutId);
    }

    /**
     * Writes one finished turn to {@code <sessionsDir>/<rolloutId>.jsonl} and queues it for the next
     * flush. Mirrors {@code enqueueState} in {@code memory/generation.ts}: the rollout id is the first
     * non-empty of conversation / SDK session / group, then the fallback, and the whole write runs
     * inside a {@code sandbox.memory.enqueue_rollout} span.
     *
     * @param source turn snapshot; the caller applies any input override before building it
     * @param fallbackRolloutId id used when none of the identities is present
     * @param tracingParent {@code Span} or {@code Trace} to parent the span under, or null
     */
    public synchronized void enqueueState(
        SandboxMemoryRollouts.RolloutSource source,
        String conversationId,
        String sdkSessionId,
        String groupId,
        String fallbackRolloutId,
        Object tracingParent
    ) {
        if (config == null || stopped) {
            return;
        }
        String rolloutId = SandboxMemoryRollouts.resolveRolloutId(
            conversationId, sdkSessionId, groupId,
            fallbackRolloutId == null ? UUID.randomUUID().toString() : fallbackRolloutId);
        MemoryRolloutPayload payload = SandboxMemoryRollouts.buildPayload(source, rolloutId);
        String transcriptPath = layout.sessionsDir() + "/" + rolloutId + ".jsonl";

        runWithSpan("sandbox.memory.enqueue_rollout", Map.of("rollout_id", rolloutId),
            tracingParent, span -> {
                SandboxMemoryStorage storage =
                    new SandboxMemoryStorage(session, backingStore, runAs);
                storage.ensureLayout(layout);
                storage.appendJsonl(transcriptPath, payload.toJson());
                pendingRolloutIds.add(rolloutId);
                return null;
            });
    }

    private static <T> T runWithSpan(String name, Map<String, Object> data, Object parent,
        Function<Span<SpanData.CustomSpanData>, T> fn) {
        if (parent instanceof Span<?> span) {
            return SandboxSpans.withSandboxSpan(name, data, fn, span);
        }
        if (parent instanceof Trace trace) {
            return SandboxSpans.withSandboxSpan(name, data, fn, trace);
        }
        return SandboxSpans.withSandboxSpan(name, data, fn);
    }

    /**
     * Runs phase one for every pending rollout (sorted for determinism), then phase two when anything
     * was written. The manager stops after the first flush, because generation is a once-per-session
     * consolidation rather than a repeating job.
     */
    public synchronized void flush() {
        if (flushing || stopped) {
            return;
        }
        flushing = true;
        List<Throwable> failures = new ArrayList<>();
        boolean wroteArtifacts = false;
        try {
            for (String rolloutId : new TreeSet<>(pendingRolloutIds)) {
                try {
                    String transcript = store == null ? null : store.readTranscript(layout, rolloutId);
                    if (transcript == null || transcript.isEmpty()) {
                        failures.add(new UserError(
                            "Memory rollout transcript was not found: "
                                + layout.rolloutTranscriptPath(rolloutId)));
                        continue;
                    }
                    MemoryRolloutArtifacts artifacts = runner == null
                        ? null
                        : runner.extract(rolloutId, transcript, config);
                    if (artifacts == null || !artifacts.validate()) {
                        continue;
                    }
                    if (store != null) {
                        store.writeArtifacts(layout, rolloutId, artifacts);
                    }
                    wroteArtifacts = true;
                } catch (RuntimeException error) {
                    failures.add(error);
                }
            }
            if (wroteArtifacts && runner != null) {
                try {
                    runner.consolidate(layout, config);
                    if (store != null) {
                        store.consolidate(layout, config.consolidationLimit());
                    }
                } catch (RuntimeException error) {
                    failures.add(error);
                }
            }
        } finally {
            pendingRolloutIds.clear();
            lastFlushFailures = List.copyOf(failures);
            stopped = true;
            flushing = false;
            unregister();
        }
    }

    /** Exposes the phase-two turn budget so runners do not re-derive the default. */
    public int phaseTwoMaxTurns() {
        return config.phaseTwoTurns();
    }

    public synchronized Optional<SandboxMemoryGenerateConfig> config() {
        return Optional.ofNullable(config);
    }

    private void unregister() {
        if (unregisterPreStopHook != null) {
            unregisterPreStopHook.run();
        }
        LinkedHashMap<String, Entry> registry = MANAGERS.get(session);
        if (registry == null) {
            return;
        }
        Entry entry = registry.get(layout.key());
        if (entry != null && entry.manager() == this) {
            registry.remove(layout.key());
        }
        if (registry.isEmpty()) {
            MANAGERS.remove(session);
        }
    }
}

