package io.agenticbox.sandbox.manifest;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Breadth-first entry walk, mirroring {@code Manifest.iterEntries()} in {@code sandbox/manifest.ts}.
 *
 * <p>Ordering matters because the rendered description is compared against TS output: siblings are
 * walked in name order, parents before children. The TS code sorts with {@code localeCompare}, whose
 * default collation is close to code-unit order for the ASCII names manifests actually use; the JVM
 * port uses {@link String#compareTo} and that difference is deliberate and documented rather than
 * silently approximated with a {@code Collator}.
 */
public final class ManifestEntries {

    /** One entry plus its logical path, joined absolute path and depth (root children are depth 1). */
    public record IterEntry(String logicalPath, String absolutePath, Entry entry, int depth) {
    }

    private ManifestEntries() {
    }

    /** Walks the manifest entries breadth-first, parents before children, siblings by name. */
    public static List<IterEntry> iterEntries(Manifest manifest) {
        List<IterEntry> out = new ArrayList<>();
        if (manifest == null) {
            return out;
        }
        List<IterEntry> queue = new ArrayList<>();
        for (Map.Entry<String, Entry> entry : sorted(manifest.entries()).entrySet()) {
            String logicalPath = normalize(entry.getKey());
            queue.add(new IterEntry(logicalPath, joinAbsolute(manifest.root(), logicalPath),
                entry.getValue(), 1));
        }
        int head = 0;
        while (head < queue.size()) {
            IterEntry current = queue.get(head++);
            out.add(current);
            if (!(current.entry() instanceof DirEntry dir)) {
                continue;
            }
            for (Map.Entry<String, Entry> child : sorted(dir.children()).entrySet()) {
                String childPath = current.logicalPath().isEmpty()
                    ? normalize(child.getKey())
                    : current.logicalPath() + "/" + normalize(child.getKey());
                queue.add(new IterEntry(childPath, joinAbsolute(manifest.root(), childPath),
                    child.getValue(), current.depth() + 1));
            }
        }
        return out;
    }

    private static Map<String, Entry> sorted(Map<String, Entry> entries) {
        return entries == null ? Map.of() : new TreeMap<>(entries);
    }

    /** Mirrors {@code normalizeRelativePath}: strips leading and trailing slashes. */
    public static String normalize(String path) {
        if (path == null) {
            return "";
        }
        String trimmed = path.trim();
        int start = 0;
        int end = trimmed.length();
        while (start < end && trimmed.charAt(start) == '/') {
            start++;
        }
        while (end > start && trimmed.charAt(end - 1) == '/') {
            end--;
        }
        return trimmed.substring(start, end);
    }

    /** Mirrors {@code joinAbsolutePath}: the root itself when the relative path is empty. */
    static String joinAbsolute(String root, String relativePath) {
        String normalizedRoot = root == null ? "" : root;
        String normalizedRelative = normalize(relativePath);
        if (normalizedRelative.isEmpty()) {
            return normalizedRoot;
        }
        if ("/".equals(normalizedRoot)) {
            return "/" + normalizedRelative;
        }
        return normalizedRoot + "/" + normalizedRelative;
    }
}

