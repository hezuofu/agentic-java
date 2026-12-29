package io.agenticbox.sandbox.entries;

/** A file entry with string content. Mirrors {@code File} in entries/types.ts. */
public record FileEntry(EntryCommon common, String content) implements Entry {

    public static FileEntry of(String content) {
        return new FileEntry(EntryCommon.empty(), content);
    }

    @Override
    public String type() {
        return "file";
    }
}
