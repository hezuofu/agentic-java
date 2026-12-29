package io.agenticbox.sandbox.memory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Optional backing store for memory files, mirroring {@code MemoryStore} in
 * {@code memory/storage.ts}. Used to hydrate files that exist outside the sandbox and to keep a copy
 * of what the sandbox wrote.
 */
public interface MemoryStore {

    byte[] read(String path);

    void write(String path, byte[] data);

    default void delete(String path) {}

    default List<String> list(String prefix) {
        return List.of();
    }

    /** In-memory implementation used by tests and by embeddings without persistent storage. */
    final class InMemory implements MemoryStore {
        private final Map<String, byte[]> files = new LinkedHashMap<>();

        @Override
        public byte[] read(String path) {
            byte[] file = files.get(normalize(path));
            return file == null ? null : file.clone();
        }

        @Override
        public void write(String path, byte[] data) {
            files.put(normalize(path), data == null ? new byte[0] : data.clone());
        }

        @Override
        public void delete(String path) {
            files.remove(normalize(path));
        }

        @Override
        public List<String> list(String prefix) {
            String normalized = normalize(prefix);
            String scan = normalized.isEmpty() ? "" : normalized + "/";
            List<String> matches = new ArrayList<>();
            for (String path : files.keySet()) {
                if (path.startsWith(scan)) {
                    matches.add(path);
                }
            }
            return matches;
        }

        /** Convenience for tests: writes UTF-8 text. */
        public void writeText(String path, String text) {
            write(path, text.getBytes(StandardCharsets.UTF_8));
        }

        private static String normalize(String path) {
            return SandboxMemoryStorage.normalizeRelativePath(path);
        }
    }
}
