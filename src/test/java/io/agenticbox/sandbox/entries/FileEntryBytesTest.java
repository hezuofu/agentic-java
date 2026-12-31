package io.agenticbox.sandbox.entries;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors {@code File.content: string | Uint8Array} in entries/types.ts. */
class FileEntryBytesTest {

    @Test
    void textAndBinaryFormsAreMutuallyExclusive() {
        FileEntry text = new FileEntry(EntryCommon.empty(), "hello");
        assertEquals("hello", text.content());
        assertNull(text.bytes());
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), text.contentAsBytes());

        FileEntry binary = FileEntry.ofBytes(new byte[] {1, 2, 3});
        assertNull(binary.content());
        assertArrayEquals(new byte[] {1, 2, 3}, binary.bytes());

        assertThrows(IllegalArgumentException.class,
            () -> new FileEntry(EntryCommon.empty(), null, null));
        assertThrows(IllegalArgumentException.class,
            () -> new FileEntry(EntryCommon.empty(), "x", new byte[] {1}));
    }

    @Test
    void binaryContentPersistsAsBase64AndRoundTrips() {
        FileEntry binary = new FileEntry(EntryCommon.empty(), null,
            "bin\u0000ary".getBytes(StandardCharsets.ISO_8859_1));
        Map<String, Object> record = io.agenticbox.sandbox.manifest.ManifestRecords
            .serializeEntry(binary);

        assertTrue(record.get("content") instanceof Map);
        @SuppressWarnings("unchecked")
        Map<String, Object> content = (Map<String, Object>) record.get("content");
        assertEquals("base64", content.get("type"));

        FileEntry restored = (FileEntry) io.agenticbox.sandbox.manifest.ManifestRecords
            .deserialize(io.agenticbox.sandbox.manifest.ManifestRecords.serialize(manifestWith(binary))
                .record())
            .entries().get("bin");
        assertArrayEquals(binary.bytes(), restored.bytes());
    }

    private static io.agenticbox.sandbox.manifest.Manifest manifestWith(FileEntry entry) {
        return io.agenticbox.sandbox.manifest.Manifest.builder()
            .root("/workspace")
            .entries(Map.of("bin", entry))
            .build();
    }

    @Test
    void textContentStillPersistsAsAPlainString() {
        FileEntry text = new FileEntry(EntryCommon.empty(), "plain");
        Map<String, Object> record = io.agenticbox.sandbox.manifest.ManifestRecords
            .serializeEntry(text);
        assertEquals("plain", record.get("content"));
    }
}
