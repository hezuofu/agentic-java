package io.agenticbox.sandbox.entries;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * A file entry whose content is either UTF-8 text or raw bytes, mirroring {@code File} in
 * entries/types.ts ({@code content: string | Uint8Array}).
 *
 * <p>Exactly one of {@code content} and {@code bytes} is non-null. Binary content persists as
 * {@code {type:'base64', data:...}}, the same wire form the reference writes.
 */
public record FileEntry(EntryCommon common, String content, byte[] bytes) implements Entry {

    public FileEntry {
        if (content == null && bytes == null) {
            throw new IllegalArgumentException("file entry requires content or bytes");
        }
        if (content != null && bytes != null) {
            throw new IllegalArgumentException("file entry accepts content or bytes, not both");
        }
        bytes = bytes == null ? null : bytes.clone();
    }

    /** Text-content form, as before binary content was supported. */
    public FileEntry(EntryCommon common, String content) {
        this(common, content, null);
    }

    /** Binary-content form. */
    public static FileEntry binary(EntryCommon common, byte[] bytes) {
        return new FileEntry(common, null, bytes);
    }

    public static FileEntry of(String content) {
        return new FileEntry(EntryCommon.empty(), content, null);
    }

    public static FileEntry ofBytes(byte[] bytes) {
        return new FileEntry(EntryCommon.empty(), null, bytes);
    }

    /** The raw bytes when this entry is binary, otherwise {@code null}. */
    public byte[] bytes() {
        return bytes == null ? null : bytes.clone();
    }

    /** The content as bytes regardless of which branch is set; text is UTF-8 encoded. */
    public byte[] contentAsBytes() {
        return bytes != null ? bytes.clone() : content.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public String type() {
        return "file";
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof FileEntry entry)) {
            return false;
        }
        return common.equals(entry.common)
                && Objects.equals(content, entry.content)
                && Arrays.equals(bytes, entry.bytes);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hash(common, content) + Arrays.hashCode(bytes);
    }

    @Override
    public String toString() {
        return "FileEntry[common=" + common + ", content=" + content
                + ", bytes=" + (bytes == null ? "null" : bytes.length + "B") + "]";
    }
}
