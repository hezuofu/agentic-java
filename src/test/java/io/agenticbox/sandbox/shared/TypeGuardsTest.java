package io.agenticbox.sandbox.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Lenient JSON readers, mirroring typeGuards.ts. */
class TypeGuardsTest {

    @Test
    void recordsExcludeListsAndNull() {
        assertTrue(TypeGuards.isRecord(Map.of()));
        assertFalse(TypeGuards.isRecord(List.of()));
        assertFalse(TypeGuards.isRecord(null));
        assertFalse(TypeGuards.isRecord("text"));
    }

    @Test
    void stringRecordsRequireEveryValueToBeString() {
        assertTrue(TypeGuards.isStringRecord(Map.of("a", "1")));
        assertFalse(TypeGuards.isStringRecord(Map.of("a", "1", "b", 2)));
        assertFalse(TypeGuards.isStringRecord(List.of("a")));
    }

    @Test
    void optionalStringsIgnoreOtherTypes() {
        Map<String, Object> value = Map.of("name", "x", "count", 3);

        assertEquals("x", TypeGuards.readOptionalString(value, "name"));
        assertNull(TypeGuards.readOptionalString(value, "count"));
        assertNull(TypeGuards.readOptionalString(value, "missing"));
        assertNull(TypeGuards.readOptionalString(null, "name"));
    }

    @Test
    void readStringFallsBackOnlyForNullAndUndefined() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("zero", 0);
        value.put("no", null);

        assertEquals("0", TypeGuards.readString(value, "zero"));
        assertEquals("", TypeGuards.readString(value, "no"));
        assertEquals("fallback", TypeGuards.readString(value, "absent", "fallback"));
        assertEquals("", TypeGuards.readString(null, "absent"));
    }

    @Test
    void numberArraysFilterNonNumbersAndReportAbsence() {
        assertEquals(List.of(1.0, 2.5), TypeGuards.readOptionalNumberArray(
                java.util.Arrays.asList(1, "x", 2.5, null)));
        assertNull(TypeGuards.readOptionalNumberArray("not a list"));
    }

    @Test
    void stringArraysFilterNonStrings() {
        assertEquals(List.of("a", "b"), TypeGuards.readStringArray(List.of("a", 2, "b")));
        assertEquals(List.of(), TypeGuards.readStringArray(Map.of()));
    }

    @Test
    void optionalRecordsKeepOnlyStringKeys() {
        Map<Object, Object> raw = new LinkedHashMap<>();
        raw.put("a", 1);
        raw.put(2, "dropped");

        assertEquals(Map.of("a", 1), TypeGuards.readOptionalRecord(raw));
        assertNull(TypeGuards.readOptionalRecord("text"));
    }

    @Test
    void optionalPrimitivesIgnoreMismatchedTypes() {
        Map<String, Object> value = Map.of("n", 4, "flag", true, "text", "no");

        assertEquals(4.0, TypeGuards.readOptionalNumber(value, "n"));
        assertNull(TypeGuards.readOptionalNumber(value, "text"));
        assertTrue(TypeGuards.readOptionalBoolean(value, "flag"));
        assertNull(TypeGuards.readOptionalBoolean(value, "text"));
        assertNull(TypeGuards.readOptionalNumber(null, "n"));
    }

    @Test
    void recordArraysKeepOnlyRecords() {
        assertEquals(List.of(Map.of("a", 1)), TypeGuards.readOptionalRecordArray(
                List.of(Map.of("a", 1), "skip", 3)));
        assertNull(TypeGuards.readOptionalRecordArray(Map.of()));
    }

    @Test
    void stringRecordsRejectMixedValues() {
        assertEquals(Map.of("a", "1"), TypeGuards.readOptionalStringRecord(Map.of("a", "1")));
        assertNull(TypeGuards.readOptionalStringRecord(Map.of("a", 1)));
        assertNull(TypeGuards.readOptionalStringRecord("text"));
    }
}
