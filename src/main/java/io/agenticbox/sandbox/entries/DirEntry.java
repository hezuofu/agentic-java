package io.agenticbox.sandbox.entries;

import java.util.Map;

/** A directory entry. Mirrors {@code Dir} in entries/types.ts. */
public record DirEntry(EntryCommon common, Map<String, Entry> children) implements Entry {

    public DirEntry {
        children = children == null ? Map.of() : Map.copyOf(children);
    }

    public static DirEntry of(Map<String, Entry> children) {
        return new DirEntry(EntryCommon.empty(), children);
    }

    @Override
    public String type() {
        return "dir";
    }
}
