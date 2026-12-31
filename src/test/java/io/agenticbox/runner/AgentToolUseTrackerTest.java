package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Pins the reference {@code AgentToolUseTracker} contract: identity keys and empty-write rules. */
class AgentToolUseTrackerTest {

    private static Agent agent(String name) {
        return Agent.builder(name).model(request -> null).build();
    }

    @Test
    void anAgentIsRememberedOnlyAfterItUsesATool() {
        var tracker = new AgentToolUseTracker();
        var first = agent("first");

        assertFalse(tracker.hasUsedTools(first));
        tracker.addToolUse(first, List.of("search"));

        assertTrue(tracker.hasUsedTools(first));
        assertEquals(List.of("search"), tracker.toolsFor(first));
    }

    @Test
    void twoAgentsWithTheSameNameStayDistinct() {
        var tracker = new AgentToolUseTracker();
        var first = agent("writer");
        var second = agent("writer");

        tracker.addToolUse(first, List.of("search"));

        assertTrue(tracker.hasUsedTools(first));
        assertFalse(tracker.hasUsedTools(second), "the tracker keys on identity, not the name");
    }

    @Test
    void anEmptyWriteIsSkippedWhenTheAgentHasNoHistoryYet() {
        var tracker = new AgentToolUseTracker();

        var writer = agent("writer");

        tracker.addToolUse(writer, List.of());

        assertFalse(tracker.hasUsedTools(writer), "an empty list is not recorded on its own");
    }

    @Test
    void anEmptyWriteCannotEraseRecordedTools() {
        var tracker = new AgentToolUseTracker();
        var writer = agent("writer");
        tracker.addToolUse(writer, List.of("search"));

        tracker.addToolUse(writer, List.of());

        assertEquals(List.of("search"), tracker.toolsFor(writer));
    }

    @Test
    void anExplicitEmptyWriteRestoresAnEmptyHistory() {
        var tracker = new AgentToolUseTracker();
        var writer = agent("writer");

        tracker.addToolUse(writer, List.of(), true);

        assertTrue(tracker.hasUsedTools(writer), "a restored checkpoint may legitimately be empty");
        assertEquals(List.of(), tracker.toolsFor(writer));
    }

    @Test
    void serializationKeysByAgentNameUnlessIdentityKeysAreSupplied() {
        var tracker = new AgentToolUseTracker();
        var writer = agent("writer");
        tracker.addToolUse(writer, List.of("search"));

        assertEquals(Map.of("writer", List.of("search")), tracker.toJson());
        assertEquals(Map.of("writer#1", List.of("search")), tracker.toJson(Map.of(writer, "writer#1")));
    }
}
