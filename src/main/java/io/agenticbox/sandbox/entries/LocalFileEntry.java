package io.agenticbox.sandbox.entries;

/** A host file copied into the sandbox. Mirrors {@code LocalFile}. */
public record LocalFileEntry(EntryCommon common, String src) implements Entry {

    public static LocalFileEntry of(String src) {
        return new LocalFileEntry(EntryCommon.empty(), src);
    }

    @Override
    public String type() {
        return "local_file";
    }
}
