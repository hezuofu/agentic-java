package io.agenticbox.sandbox.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Identity-keyed agent bookkeeping. Mirrors {@code sandbox/runtime/agentKeys.ts} in the parts that do
 * not depend on walking an agent graph: {@code getObjectId}, the per-agent concurrency guard
 * ({@code acquireSandboxAgent} / {@code releaseSandboxAgents}) and the {@code agent-&gt;key} index.
 *
 * <p>Everything here is keyed by <b>object identity</b>, like the reference's {@code WeakMap}s: two
 * agents that merely look equal are different agents and must not share a key or a guard. Java does
 * not collect keys on its own, so {@link #forget(Object)} exists for finished agents.</p>
 *
 * <p><b>Why this matters:</b> one agent instance may only run once at a time. A second run that tries
 * to reuse the same instance would give two turns the same sandbox session, so it is refused instead
 * of corrupting the session.</p>
 */
public final class SandboxAgentKeyRegistry {

    private static final Map<Object, Integer> OBJECT_IDS =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Object, Guard> GUARDS =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private static int nextObjectId = 1;

    private SandboxAgentKeyRegistry() {}

    private static final class Guard {
        private int activeRuns;
    }

    /** Mirrors {@code allocateUniqueAgentKey}: {@code name}, then {@code name_2}, {@code name_3}, … */
    public static String allocateUniqueAgentKey(
            String agentName, Map<String, Integer> counts, java.util.Set<String> usedKeys) {
        String name = agentName == null ? "" : agentName;
        while (true) {
            int count = counts.getOrDefault(name, 0);
            counts.put(name, count + 1);
            String candidate = count == 0 ? name : name + "_" + (count + 1);
            if (!usedKeys.contains(candidate)) {
                usedKeys.add(candidate);
                return candidate;
            }
        }
    }

    /** Mirrors {@code getObjectId}: a stable, dense id per object identity. */
    public static synchronized int objectId(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("An object must be provided to look up its id.");
        }
        Integer existing = OBJECT_IDS.get(value);
        if (existing != null) {
            return existing;
        }
        int assigned = nextObjectId++;
        OBJECT_IDS.put(value, assigned);
        return assigned;
    }

    /**
     * Mirrors {@code acquireSandboxAgent}: an agent that is already running cannot be started again,
     * and the failure names the agent so the caller knows which one to stop reusing.
     */
    public static int acquire(Object agent, String agentName) {
        int id = objectId(agent);
        Guard guard = GUARDS.computeIfAbsent(agent, key -> new Guard());
        synchronized (guard) {
            if (guard.activeRuns > 0) {
                throw new IllegalStateException(
                        "SandboxAgent '" + (agentName == null ? "" : agentName)
                                + "' cannot be reused concurrently across runs");
            }
            guard.activeRuns += 1;
        }
        return id;
    }

    /** Mirrors {@code releaseSandboxAgents}: an unmatched release never drives the count negative. */
    public static void release(Object agent) {
        if (agent == null) {
            return;
        }
        Guard guard = GUARDS.get(agent);
        if (guard == null) {
            return;
        }
        synchronized (guard) {
            guard.activeRuns = Math.max(0, guard.activeRuns - 1);
        }
    }

    /** Releases every agent in {@code agents}, mirroring {@code releaseSandboxAgents(agents)}. */
    public static void releaseAll(Iterable<?> agents) {
        if (agents == null) {
            return;
        }
        for (Object agent : agents) {
            release(agent);
        }
    }

    /** Number of runs currently holding {@code agent}; 0 means it is free. */
    public static int activeRuns(Object agent) {
        Guard guard = GUARDS.get(agent);
        if (guard == null) {
            return 0;
        }
        synchronized (guard) {
            return guard.activeRuns;
        }
    }

    /** Releases the id and guard for {@code agent}; the reference's WeakMaps would collect them. */
    public static void forget(Object agent) {
        OBJECT_IDS.remove(agent);
        GUARDS.remove(agent);
    }

    /** Clears every identity record between tests. */
    public static synchronized void resetForTests() {
        OBJECT_IDS.clear();
        GUARDS.clear();
        nextObjectId = 1;
    }

    /**
     * Mirrors {@code allocateAgentKeys} over an explicit reachable-agent list (the JVM agent targets
     * handoffs by name, so the graph is supplied by the caller rather than discovered here).
     */
    public static Map<Integer, String> allocateAgentKeys(List<?> reachableAgents, List<String> names) {
        Map<Integer, String> keys = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        java.util.Set<String> usedKeys = new java.util.LinkedHashSet<>();
        List<?> agents = reachableAgents == null ? List.of() : reachableAgents;
        for (int index = 0; index < agents.size(); index++) {
            String name = names != null && index < names.size() ? names.get(index) : "";
            keys.put(objectId(agents.get(index)), allocateUniqueAgentKey(name, counts, usedKeys));
        }
        return keys;
    }

    /** Mirrors {@code indexAgentsByKey}: agent key to agent, dropping agents without a key. */
    public static Map<String, Object> indexAgentsByKey(List<?> reachableAgents, Map<Integer, String> keys) {
        Map<String, Object> byKey = new LinkedHashMap<>();
        for (Object agent : reachableAgents == null ? List.<Object>of() : reachableAgents) {
            String key = keys == null ? null : keys.get(objectId(agent));
            if (key != null) {
                byKey.put(key, agent);
            }
        }
        return byKey;
    }

    /** Copy of the identity ids assigned so far, for diagnostics and tests. */
    public static Map<Object, Integer> assignedIds() {
        synchronized (OBJECT_IDS) {
            return new LinkedHashMap<>(OBJECT_IDS);
        }
    }

    /** Optional id for {@code agent} without assigning a new one. */
    public static Optional<Integer> existingObjectId(Object agent) {
        return Optional.ofNullable(OBJECT_IDS.get(agent));
    }

    /** Convenience for tests: the ids of {@code agents} in order. */
    public static List<Integer> objectIds(List<?> agents) {
        List<Integer> ids = new ArrayList<>();
        for (Object agent : agents == null ? List.<Object>of() : agents) {
            ids.add(objectId(agent));
        }
        return ids;
    }
}
