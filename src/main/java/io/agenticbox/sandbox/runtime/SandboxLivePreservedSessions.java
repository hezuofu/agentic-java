package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.session.SandboxSession;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Remembers owned sessions that stayed alive across a turn, mirroring
 * {@code runtime/livePreservedSessions.ts`. The point of the registry is reuse: a preserved session
 * that can be reattached saves a container start, but one whose reuse was rejected must still be
 * closed at cleanup time instead of lingering.
 *
 * <p>The TS version keys the registry by {@code RunState}. The JVM runtime has no run state object, so
 * the caller passes an owner token and identity is used — the same contract without the coupling.
 */
public final class SandboxLivePreservedSessions {

    private static final Map<Object, LinkedHashSet<Entry>> REGISTRY = new IdentityHashMap<>();

    private SandboxLivePreservedSessions() {}

    /** A preserved session plus whether reusing it was rejected. */
    public static final class Entry {
        private final String agentKey;
        private final String backendId;
        private final String currentAgentName;
        private final SandboxSession session;
        private boolean reuseRejected;

        Entry(String agentKey, String backendId, String currentAgentName, SandboxSession session,
              boolean reuseRejected) {
            this.agentKey = agentKey;
            this.backendId = backendId;
            this.currentAgentName = currentAgentName == null ? "" : currentAgentName;
            this.session = session;
            this.reuseRejected = reuseRejected;
        }

        public String agentKey() {
            return agentKey;
        }

        public String backendId() {
            return backendId;
        }

        public String currentAgentName() {
            return currentAgentName;
        }

        public SandboxSession session() {
            return session;
        }

        public boolean reuseRejected() {
            return reuseRejected;
        }

        void reject() {
            this.reuseRejected = true;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Entry entry && entry.agentKey.equals(agentKey) && entry.session == session;
        }

        @Override
        public int hashCode() {
            return agentKey.hashCode() * 31 + System.identityHashCode(session);
        }
    }

    /**
     * Records the preserved owned sessions described by a serialized state. Entries the state marks as
     * needing fresh creation are remembered as rejected, so cleanup knows to close them.
     */
    public static synchronized void remember(
        Object owner, SerializedSandboxState serializedState, Map<String, SandboxSession> sessionsByAgentKey
    ) {
        if (owner == null || serializedState == null) {
            return;
        }
        LinkedHashSet<Entry> existingEntries = REGISTRY.getOrDefault(owner, new LinkedHashSet<>());
        Set<SandboxSession> rejectedSessions = new LinkedHashSet<>();
        for (Entry entry : existingEntries) {
            if (entry.reuseRejected()) {
                rejectedSessions.add(entry.session());
            }
        }
        LinkedHashSet<Entry> merged = new LinkedHashSet<>(existingEntries);
        for (Map.Entry<String, SerializedSessionEntry> item : serializedState.sessionsByAgent().entrySet()) {
            String agentKey = item.getKey();
            SerializedSessionEntry serialized = item.getValue();
            if (!serialized.preservedOwnedSession()) {
                continue;
            }
            boolean reuseRejected = !serialized.reuseLiveSession() && serialized.requiresFreshCreation();
            if (!serialized.reuseLiveSession() && !reuseRejected) {
                continue;
            }
            SandboxSession session = sessionsByAgentKey == null ? null : sessionsByAgentKey.get(agentKey);
            if (session == null) {
                continue;
            }
            Entry match = null;
            for (Entry candidate : merged) {
                if (candidate.agentKey().equals(agentKey) && candidate.session() == session) {
                    match = candidate;
                    break;
                }
            }
            if (match != null) {
                if (rejectedSessions.contains(session)) {
                    match.reject();
                }
                continue;
            }
            merged.add(new Entry(
                agentKey, serialized.backendId(), serialized.currentAgentName(), session,
                reuseRejected || rejectedSessions.contains(session)));
        }
        if (merged.isEmpty()) {
            REGISTRY.remove(owner);
        } else {
            REGISTRY.put(owner, merged);
        }
    }

    /** Drops entries that were never rejected; rejected ones stay until they are closed. */
    public static synchronized void forget(Object owner) {
        LinkedHashSet<Entry> entries = REGISTRY.get(owner);
        if (entries == null) {
            return;
        }
        entries.removeIf(entry -> !entry.reuseRejected());
        if (entries.isEmpty()) {
            REGISTRY.remove(owner);
        }
    }

    public static synchronized boolean hasRejected(Object owner) {
        return entries(owner).stream().anyMatch(Entry::reuseRejected);
    }

    public static synchronized void forgetHandle(Object owner, SandboxSession session) {
        LinkedHashSet<Entry> entries = owner == null ? null : REGISTRY.get(owner);
        if (entries == null) {
            return;
        }
        entries.removeIf(entry -> entry.session() == session);
        if (entries.isEmpty()) {
            REGISTRY.remove(owner);
        }
    }

    /** Remembers a freshly created session in place of a rejected one, marked as rejected. */
    public static synchronized void rememberRejectedHandle(Object owner, Entry source, SandboxSession session) {
        if (owner == null || session == null) {
            return;
        }
        LinkedHashSet<Entry> entries = REGISTRY.computeIfAbsent(owner, key -> new LinkedHashSet<>());
        for (Entry entry : entries) {
            if (entry.session() == session) {
                entry.reject();
                return;
            }
        }
        entries.add(new Entry(
            source == null ? "" : source.agentKey(),
            source == null ? "" : source.backendId(),
            source == null ? "" : source.currentAgentName(),
            session,
            true));
    }

    public static synchronized void rejectHandle(Object owner, SandboxSession session) {
        LinkedHashSet<Entry> entries = owner == null ? null : REGISTRY.get(owner);
        if (entries == null) {
            return;
        }
        for (Entry entry : entries) {
            if (entry.session() == session) {
                entry.reject();
            }
        }
    }

    public static synchronized List<Entry> entries(Object owner) {
        LinkedHashSet<Entry> entries = owner == null ? null : REGISTRY.get(owner);
        return entries == null ? List.of() : List.copyOf(entries);
    }

    /** Rejected sessions are closed by cleanup; everything else can be left to the client. */
    public static synchronized List<Entry> rejectedEntries(Object owner) {
        return entries(owner).stream().filter(Entry::reuseRejected).toList();
    }

    /** Agent keys the serialized state preserved without a live session to reuse. */
    public static Set<String> agentKeysWithoutLiveReuse(SerializedSandboxState serializedState) {
        Set<String> keys = new LinkedHashSet<>();
        if (serializedState == null) {
            return keys;
        }
        for (Map.Entry<String, SerializedSessionEntry> item : serializedState.sessionsByAgent().entrySet()) {
            SerializedSessionEntry entry = item.getValue();
            if (entry.preservedOwnedSession() && !entry.reuseLiveSession()) {
                keys.add(item.getKey());
            }
        }
        return keys;
    }

    /**
     * Finds the live session for an agent key, preferring one that was rejected so the caller sees the
     * stale handle instead of reusing it silently.
     */
    public static synchronized Optional<Entry> livePreservedSession(
        Object owner, String backendId, String agentKey, SerializedSessionEntry serializedEntry
    ) {
        if (serializedEntry == null || !serializedEntry.preservedOwnedSession() || owner == null) {
            return Optional.empty();
        }
        List<Entry> matches = entries(owner).stream()
            .filter(entry -> entry.agentKey().equals(agentKey) && entry.backendId().equals(backendId))
            .toList();
        if (matches.isEmpty()) {
            return Optional.empty();
        }
        Set<SandboxSession> rejectedSessions = new LinkedHashSet<>();
        for (Entry entry : entries(owner)) {
            if (entry.reuseRejected()) {
                rejectedSessions.add(entry.session());
            }
        }
        for (Entry match : matches) {
            if (rejectedSessions.contains(match.session())) {
                return Optional.of(match);
            }
        }
        return Optional.of(matches.get(0));
    }

    /** Drops every remembered entry; only for tests. */
    public static synchronized void resetForTests() {
        REGISTRY.clear();
    }
}
