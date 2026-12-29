package io.agenticbox.tool.invocation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Canonical stable-stringify behavior, mirroring the TS {@code stableStringify}. */
class StableStringifyTest {

    private final ObjectMapper json = new ObjectMapper();

    /** The literal six-character text backslash-u-0-0-0-0 (not the NUL character). */
    private static final String BACKSLASH_U0000 = "\\" + "u0000";

    @Test
    void sortsObjectKeys() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("b", 2);
        value.put("a", 1);
        value.put("c", 3);
        assertEquals("{\"a\":1,\"b\":2,\"c\":3}", ToolInvocationFingerprint.stableStringify(value));
    }

    @Test
    void sortsUnicodeKeysWithoutLocaleDependence() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("ä", 1);
        value.put("z", 2);
        String result = ToolInvocationFingerprint.stableStringify(value);
        assertTrue(result.indexOf("\"z\"") < result.indexOf("\"ä\""),
                "U+007A must sort before U+00E4 regardless of locale");
        assertEquals("{\"z\":2,\"ä\":1}", result);
    }

    @Test
    void preservesArrayOrder() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("items", List.of(3, 1, 2));
        assertEquals("{\"items\":[3,1,2]}", ToolInvocationFingerprint.stableStringify(value));
    }

    @Test
    void sortsNestedObjectKeysAndPreservesNestedArrayOrder() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("z", List.of(1, 2));
        nested.put("a", List.of(2, 1));
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("inner", nested);
        assertEquals("{\"inner\":{\"a\":[2,1],\"z\":[1,2]}}", ToolInvocationFingerprint.stableStringify(root));
    }

    @Test
    void handlesJsonNodeInputs() throws Exception {
        JsonNode node = json.readTree("{\"b\":2,\"a\":1,\"arr\":[1,2,3]}");
        assertEquals("{\"a\":1,\"arr\":[1,2,3],\"b\":2}", ToolInvocationFingerprint.stableStringify(node));
    }

    @Test
    void nullAndEmptyBehavior() {
        assertEquals("null", ToolInvocationFingerprint.stableStringify(null));
        assertEquals("{}", ToolInvocationFingerprint.stableStringify(Map.of()));
        assertEquals("[]", ToolInvocationFingerprint.stableStringify(List.of()));
        assertEquals("\"\"", ToolInvocationFingerprint.stableStringify(""));
        assertEquals("[null,null]", ToolInvocationFingerprint.stableStringify(Arrays.asList(null, null)));
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("a", null);
        assertEquals("{\"a\":null}", ToolInvocationFingerprint.stableStringify(map));
    }

    @Test
    void escapesStringsProperly() {
        assertEquals("\"a\\\"b\\\\c\"", ToolInvocationFingerprint.stableStringify("a\"b\\c"));
        // A NUL character in the input must be escaped to the literal text backslash-u-0-0-0-0.
        String inputWithNul = "" + (char) 0 + "openai-agents-json:x";
        String expected = "\"" + BACKSLASH_U0000 + "openai-agents-json:x" + "\"";
        assertEquals(expected, ToolInvocationFingerprint.stableStringify(inputWithNul));
    }

    @Test
    void writesBooleansAndPrimitives() {
        assertEquals("true", ToolInvocationFingerprint.stableStringify(true));
        assertEquals("false", ToolInvocationFingerprint.stableStringify(false));
        assertEquals("42", ToolInvocationFingerprint.stableStringify(42));
        assertEquals("-7", ToolInvocationFingerprint.stableStringify(-7L));
        assertEquals("1.5", ToolInvocationFingerprint.stableStringify(1.5));
        assertEquals("100000000000000000000", ToolInvocationFingerprint.stableStringify(1e20));
    }

    @Test
    void writesPrimitiveArrays() {
        int[] values = {3, 1, 2};
        assertEquals("[3,1,2]", ToolInvocationFingerprint.stableStringify(values));
        Object[] nested = {1, new String[]{"a", "b"}};
        assertEquals("[1,[\"a\",\"b\"]]", ToolInvocationFingerprint.stableStringify(nested));
    }

    @Test
    void rejectsNonFiniteNumbersWithoutLeakingValues() {
        assertThrows(ToolInvocationException.class,
                () -> ToolInvocationFingerprint.stableStringify(Double.NaN));
        assertThrows(ToolInvocationException.class,
                () -> ToolInvocationFingerprint.stableStringify(Double.POSITIVE_INFINITY));
        assertThrows(ToolInvocationException.class,
                () -> ToolInvocationFingerprint.stableStringify(Double.NEGATIVE_INFINITY));
        assertThrows(ToolInvocationException.class,
                () -> ToolInvocationFingerprint.stableStringify(Float.NaN));
    }

    @Test
    void rejectsUnsupportedTypesWithoutLeakingPayload() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("secret", new Object());
        ToolInvocationException error = assertThrows(ToolInvocationException.class,
                () -> ToolInvocationFingerprint.stableStringify(map));
        assertFalse(error.getMessage().contains("secret"));
        assertThrows(ToolInvocationException.class,
                () -> ToolInvocationFingerprint.stableStringify(LocalDate.of(2026, 1, 1)));
    }

    @Test
    void normalizesDoubleZeroAndIntegrals() {
        // JS JSON.stringify(-0) is "0" for a plain value; tokenization preserves -0 in arguments.
        assertEquals("0", ToolInvocationFingerprint.stableStringify(-0.0));
        assertEquals("9007199254740992", ToolInvocationFingerprint.stableStringify(9007199254740992.0));
        assertEquals("1e+21", ToolInvocationFingerprint.stableStringify(1e21));
    }

    @Test
    void jsonNodeWithNanRejected() {
        JsonNode nan = json.getNodeFactory().numberNode(Double.NaN);
        ToolInvocationException error = assertThrows(ToolInvocationException.class,
                () -> ToolInvocationFingerprint.stableStringify(nan));
        assertFalse(error.getMessage().contains("NaN"));
    }
}
