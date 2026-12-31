package io.agenticbox.sandbox.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Covers {@link ShellQuote}, {@link StableJson} hooks and the {@link HostPaths} helpers. */
class SharedHelpersTest {

    @Test
    void shellQuoteWrapsAndEscapesEmbeddedQuotes() {
        assertEquals("'plain'", ShellQuote.shellQuote("plain"));
        assertEquals("''", ShellQuote.shellQuote(""));
        assertEquals("'it'\\''s'", ShellQuote.shellQuote("it's"));
        assertEquals("'a'\\'''\\''b'", ShellQuote.shellQuote("a''b"));
    }

    @Test
    void stableJsonDefaultsEncodeBytesAndSortKeys() {
        assertEquals(
            "{\"alpha\":1,\"beta\":{\"data\":[1,255],\"type\":\"Uint8Array\"}}",
            StableJson.stringify(new TreeMap<>(Map.of("beta", new byte[] {1, (byte) 0xFF}, "alpha", 1))));
    }

    @Test
    void stableJsonOptionsCustomiseBytesAndNonPlainObjects() {
        StableJson.Options options = StableJson.Options.builder()
            .encodeBytes(bytes -> "b64:" + bytes.length)
            .encodeNonPlainObject(value -> "custom:" + value.getClass().getSimpleName())
            .build();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("bytes", new byte[] {1, 2, 3});
        payload.put("pattern", java.util.regex.Pattern.compile("x"));
        assertEquals(
            "{\"bytes\":\"b64:3\",\"pattern\":\"custom:Pattern\"}",
            StableJson.stringify(payload, options));
    }

    @Test
    void stableJsonDropsFunctionsUnlessEncoded() {
        Runnable noop = () -> {};
        assertEquals("{\"fn\":null}", StableJson.stringify(Map.of("fn", noop)));
        StableJson.Options named = StableJson.Options.builder()
            .encodeFunction(value -> "fn")
            .build();
        assertEquals("{\"fn\":\"fn\"}", StableJson.stringify(Map.of("fn", noop), named));
    }

    @Test
    void stableJsonValueExposesJsonReadyTree() {
        Object tree = StableJson.value(Map.of("list", List.of(1, Map.of("b", 2, "a", 1))));
        assertTrue(tree instanceof Map<?, ?>);
        String text = StableJson.stringify(tree);
        assertEquals("{\"list\":[1,{\"a\":1,\"b\":2}]}", text);
    }

    @Test
    void hostPathContainmentDistinguishesSelfFromDescendant() {
        Path root = Path.of("/workspace/root");
        assertTrue(HostPaths.isHostPathWithinRoot(root, Path.of("/workspace/root")));
        assertFalse(HostPaths.isHostPathStrictlyWithinRoot(root, Path.of("/workspace/root")));
        assertTrue(HostPaths.isHostPathStrictlyWithinRoot(root, Path.of("/workspace/root/a")));
        assertFalse(HostPaths.isHostPathWithinRoot(root, Path.of("/workspace/other")));
        assertFalse(HostPaths.isHostPathWithinRoot(root, Path.of("/workspace/root/../other")));
    }

    @Test
    void relativePathEscapesRootOnlyForParentOrAbsolute() {
        assertFalse(HostPaths.relativeHostPathEscapesRoot(""));
        assertFalse(HostPaths.relativeHostPathEscapesRoot("dir/file"));
        assertTrue(HostPaths.relativeHostPathEscapesRoot(".."));
        assertTrue(HostPaths.relativeHostPathEscapesRoot("../x"));
        assertTrue(HostPaths.relativeHostPathEscapesRoot("/abs"));
    }
}
