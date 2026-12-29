package io.agenticbox;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Trusted checkpoint storage. Callers must enforce ownership and protect sensitive contents. */
public interface CheckpointStore {
    void save(String token, String json);

    /** Remove and return a checkpoint atomically; return null if it does not exist. */
    String take(String token);

    final class Memory implements CheckpointStore {
        private final Map<String, String> entries = new ConcurrentHashMap<>();
        @Override public void save(String token, String json) {
            if (entries.putIfAbsent(token, json) != null) throw new IllegalStateException("Checkpoint already exists");
        }
        @Override public String take(String token) { return entries.remove(token); }
    }
}
