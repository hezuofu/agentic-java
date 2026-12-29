package io.agenticbox.sandbox.entries;

/** A host directory mirrored into the sandbox. Mirrors {@code LocalDir}. */
public record LocalDirEntry(EntryCommon common, String src) implements Entry {

    public static LocalDirEntry of(String src) {
        return new LocalDirEntry(EntryCommon.empty(), src);
    }

    @Override
    public String type() {
        return "local_dir";
    }
}
