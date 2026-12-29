package io.agenticbox.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.tracing.Tracing;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Model tracing modes and prompt references, mirroring model.ts. */
class ModelTracingTest {

    @Test
    void wireValuesMatchTheTypeScriptUnion() {
        assertEquals(Boolean.FALSE, ModelTracing.DISABLED.toJson());
        assertEquals(Boolean.TRUE, ModelTracing.ENABLED.toJson());
        assertEquals("enabled_without_data", ModelTracing.ENABLED_WITHOUT_DATA.toJson());
    }

    @Test
    void fromValueParsesBothUnionArms() {
        assertEquals(ModelTracing.DISABLED, ModelTracing.fromValue(Boolean.FALSE));
        assertEquals(ModelTracing.ENABLED, ModelTracing.fromValue(Boolean.TRUE));
        assertEquals(ModelTracing.ENABLED_WITHOUT_DATA, ModelTracing.fromValue("enabled_without_data"));
    }

    @Test
    void fromValueRejectsAnythingElse() {
        assertThrows(IllegalArgumentException.class, () -> ModelTracing.fromValue(null));
        assertThrows(IllegalArgumentException.class, () -> ModelTracing.fromValue("true"));
        assertThrows(IllegalArgumentException.class, () -> ModelTracing.fromValue(1));
    }

    @Test
    void enabledStatesCarryDifferentDataPermissions() {
        assertFalse(ModelTracing.DISABLED.isEnabled());
        assertTrue(ModelTracing.ENABLED.isEnabled());
        assertTrue(ModelTracing.ENABLED_WITHOUT_DATA.isEnabled());
        assertTrue(ModelTracing.ENABLED.includesData());
        assertFalse(ModelTracing.ENABLED_WITHOUT_DATA.includesData());
        assertFalse(ModelTracing.DISABLED.includesData());
    }

    @Test
    void getTracingFollowsDisabledThenSensitiveDataOrder() {
        assertEquals(ModelTracing.DISABLED, Tracing.modelTracing(true, true));
        assertEquals(ModelTracing.DISABLED, Tracing.modelTracing(true, false));
        assertEquals(ModelTracing.ENABLED, Tracing.modelTracing(false, true));
        assertEquals(ModelTracing.ENABLED_WITHOUT_DATA, Tracing.modelTracing(false, false));
    }

    @Test
    void promptRejectsBlankIdsAndVersions() {
        assertEquals("Prompt promptId must be non-empty.",
            assertThrows(IllegalArgumentException.class, () -> new Prompt(" ")).getMessage());
        assertThrows(IllegalArgumentException.class, () -> new Prompt(null));
        assertThrows(IllegalArgumentException.class, () -> new Prompt("p", " "));
    }

    @Test
    void promptVariablesAreImmutableCopies() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("name", "alice");
        Prompt prompt = new Prompt("greeting", "3", raw);
        raw.put("name", "mallory");

        assertEquals("alice", prompt.variables().get("name"));
        assertThrows(UnsupportedOperationException.class, () -> prompt.variables().put("x", "y"));
    }

    @Test
    void promptWithVariableDoesNotMutateTheReceiver() {
        Prompt base = new Prompt("greeting");
        Prompt next = base.withVariable("name", "alice");

        assertTrue(base.variables().isEmpty());
        assertEquals("alice", next.variables().get("name"));
        assertEquals("greeting", next.promptId());
        assertNull(next.version());
    }

    @Test
    void promptWithVariablesIsANoOpForEmptyInput() {
        Prompt base = new Prompt("greeting", "1", Map.of("a", "b"));
        assertEquals(base, base.withVariables(Map.of()));
        assertEquals(base, base.withVariables(null));
        assertEquals(Map.of("a", "b", "c", "d"), base.withVariables(Map.of("c", "d")).variables());
    }
}
