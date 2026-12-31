package io.agenticbox.sandbox.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Environment entry normalization, mirroring the EnvEntry union in manifest.ts. */
class EnvEntriesTest {

    @Test
    void stringsBecomeStaticValues() {
        Environment environment = EnvEntries.normalizeEntry("plain");

        assertEquals("plain", environment.value());
        assertFalse(environment.hasResolver());
    }

    @Test
    void environmentsPassThroughUntouched() {
        Environment original = Environment.ephemeral("temp");

        assertSame(original, EnvEntries.normalizeEntry(original));
    }

    @Test
    void resolversBecomeLazyValues() {
        Environment environment = EnvEntries.normalizeEntry((Supplier<String>) () -> "resolved");

        assertTrue(environment.hasResolver());
        assertEquals("resolved", environment.resolve());
    }

    @Test
    void aNullResolvedValueReadsAsEmpty() {
        Environment environment = EnvEntries.normalizeEntry((Supplier<String>) () -> null);

        assertEquals("", environment.resolve());
    }

    @Test
    void envValueRecordsKeepTheirFlags() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("value", "seed");
        raw.put("ephemeral", true);
        raw.put("description", "boot value");

        Environment environment = EnvEntries.normalizeEntry(raw);

        assertEquals("seed", environment.value());
        assertTrue(environment.ephemeral());
        assertEquals("boot value", environment.description());
    }

    @Test
    void serializedReferencesGoThroughTheRegistry() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("type", "__testEnvReference");
        record.put("payload", "x");

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> EnvEntries.normalizeEntry(record));

        assertTrue(error.getMessage().contains("__testEnvReference"), error.getMessage());
    }

    @Test
    void unsupportedShapesAreRefused() {
        assertEquals("Manifest environment value must not be null.",
            assertThrows(IllegalArgumentException.class, () -> EnvEntries.normalizeEntry(null))
                .getMessage());
        assertThrows(IllegalArgumentException.class, () -> EnvEntries.normalizeEntry(42));
        assertThrows(IllegalArgumentException.class,
            () -> EnvEntries.normalizeEntry(Map.of(1, "value")));
    }

    @Test
    void environmentMapsAreNormalizedInOrder() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("A", "one");
        raw.put("B", (Supplier<String>) () -> "two");

        Map<String, Environment> normalized = EnvEntries.normalizeEnvironment(raw);

        assertEquals(java.util.List.of("A", "B"), new java.util.ArrayList<>(normalized.keySet()));
        assertEquals("one", normalized.get("A").value());
        assertEquals("two", normalized.get("B").resolve());
        assertTrue(EnvEntries.normalizeEnvironment(null).isEmpty());
        assertTrue(EnvEntries.normalizeEnvironment(Map.of()).isEmpty());
    }

    @Test
    void blankNamesAreRejected() {
        assertThrows(IllegalArgumentException.class,
            () -> EnvEntries.normalizeEnvironment(Map.of(" ", "value")));
    }
}
