package io.agenticbox.sandbox.runtime;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Cache of prepared sandbox agents. Mirrors {@code getPreparedAgent}'s three side tables in
 * {@code runtime/manager.ts}: {@code preparedAgents}, {@code preparedSessions} and
 * {@code preparedManifestSignatures}.
 *
 * <p>A cached entry is only reused when <b>all three</b> still match: the same agent identity, the
 * same live session object, and the same manifest signature. The signature matters because capability
 * instructions embed a rendered filesystem view — a manifest edit on an unchanged session would
 * otherwise hand the agent a stale view of its files.</p>
 *
 * <p>Keyed by identity throughout, like the reference's maps keyed by {@code getObjectId(agent)}: a
 * look-alike agent must not inherit a prepared instance that was bound to another session.</p>
 */
public final class PreparedAgentCache<T> {

    private record Entry<T>(T prepared, Object session, String manifestSignature) {
    }

    private final Map<Object, Entry<T>> entries = Collections.synchronizedMap(new IdentityHashMap<>());

    /** Returns the cached value only when agent identity, session identity and signature all match. */
    public Optional<T> get(Object agent, Object session, String manifestSignature) {
        if (agent == null) {
            return Optional.empty();
        }
        Entry<T> entry = entries.get(agent);
        if (entry == null) {
            return Optional.empty();
        }
        if (entry.session() != session) {
            return Optional.empty();
        }
        if (!java.util.Objects.equals(entry.manifestSignature(), manifestSignature)) {
            return Optional.empty();
        }
        return Optional.ofNullable(entry.prepared());
    }

    /** Stores {@code prepared} for the triple (agent, session, signature), replacing any older entry. */
    public void put(Object agent, Object session, String manifestSignature, T prepared) {
        if (agent == null) {
            throw new IllegalArgumentException("A prepared agent needs the agent it was prepared from.");
        }
        entries.put(agent, new Entry<>(prepared, session, manifestSignature));
    }

    /** Drops the entry for {@code agent} only; used when a single agent stops being reusable. */
    public void forget(Object agent) {
        entries.remove(agent);
    }

    /** Mirrors the reference's {@code preparedAgents.clear()} in cleanup: every entry is dropped. */
    public void clear() {
        entries.clear();
    }

    /** Number of cached agents. */
    public int size() {
        return entries.size();
    }

    /** True when {@code agent} has any entry, whatever its session or signature. */
    public boolean contains(Object agent) {
        return entries.containsKey(agent);
    }

    /** Signature currently recorded for {@code agent}, or null. */
    public String signatureFor(Object agent) {
        Entry<T> entry = entries.get(agent);
        return entry == null ? null : entry.manifestSignature();
    }

    /** Session currently recorded for {@code agent}, or null. */
    public Object sessionFor(Object agent) {
        Entry<T> entry = entries.get(agent);
        return entry == null ? null : entry.session();
    }
}
