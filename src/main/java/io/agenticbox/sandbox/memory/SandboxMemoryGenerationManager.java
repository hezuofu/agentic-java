package io.agenticbox.sandbox.memory;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.session.SandboxSession;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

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
    private String runAs;
    private final Set<String> pendingRolloutIds = new LinkedHashSet<>();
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
        SandboxMemoryStore store
    ) {
        this.session = session;
        this.layout = layout;
        this.config = config;
        this.generationSignature = config.signature();
        this.runAs = runAs;
        this.runner = runner;
        this.store = store;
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
                existing.manager().updateRuntimeContext(runAs, runner, store);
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
            new SandboxMemoryGenerationManager(session, normalized, config, runAs, runner, store);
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
        this.runAs = runAs;
        this.runner = runner;
        this.store = store;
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
