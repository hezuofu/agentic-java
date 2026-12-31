package io.agenticbox.sandbox.runtime;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Run-state keyed agent identity registry. Mirrors {@code sandboxAgentIdentitiesByRunState} in
 * {@code runtime/manager.ts}: within one run, a rebuilt manager must keep the same agent keys and the
 * same {@code agent-&gt;key} index, otherwise the second turn would allocate {@code writer_2} for an
 * agent that is still {@code writer} and look for a session under a key nobody owns.
 *
 * <p>The registry is in-memory only, exactly like the reference's {@code WeakMap}: it is not part of
 * the checkpoint, so a resumed process rebuilds it. It is keyed by run-state <b>identity</b> — two
 * runs that happen to carry equal payloads are different runs.</p>
 */
public final class SandboxRunStateIdentities {

    /** Agent keys plus the reverse index a manager rebuilds from. */
    public record Registry(Map<Integer, String> agentKeys, Map<String, Object> agentsByKey) {
        public Registry {
            agentKeys = agentKeys == null ? Map.of() : Map.copyOf(agentKeys);
            agentsByKey = agentsByKey == null ? Map.of() : Map.copyOf(agentsByKey);
        }

        public static Registry empty() {
            return new Registry(Map.of(), Map.of());
        }
    }

    private static final Map<Object, Registry> REGISTRIES =
            Collections.synchronizedMap(new IdentityHashMap<>());

    private SandboxRunStateIdentities() {}

    /** Registry previously stored for {@code runState}, if any. */
    public static Optional<Registry> get(Object runState) {
        if (runState == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(REGISTRIES.get(runState));
    }

    /** Stores the registry for {@code runState}; equal payloads never share one. */
    public static Registry set(Object runState, Registry registry) {
        if (runState == null) {
            throw new IllegalArgumentException("A run state is required to store agent identities.");
        }
        Registry value = registry == null ? Registry.empty() : registry;
        REGISTRIES.put(runState, value);
        return value;
    }

    /**
     * Mirrors the reference's {@code sandboxAgentIdentitiesByRunState.delete(state)}: called when a
     * cleanup left no preserved sessions behind, so the next run must re-index its agent graph.
     */
    public static void clear(Object runState) {
        if (runState != null) {
            REGISTRIES.remove(runState);
        }
    }

    /** Number of run states currently holding a registry. */
    public static int size() {
        return REGISTRIES.size();
    }

    /** Copy of the stored registries, keyed by run-state identity. */
    public static Map<Object, Registry> snapshot() {
        synchronized (REGISTRIES) {
            return new LinkedHashMap<>(REGISTRIES);
        }
    }

    /** Clears every registry between tests. */
    public static void resetForTests() {
        synchronized (REGISTRIES) {
            REGISTRIES.clear();
        }
    }
}
