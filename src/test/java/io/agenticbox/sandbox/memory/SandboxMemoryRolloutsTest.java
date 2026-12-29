package io.agenticbox.sandbox.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.InputGuardrailTripwireTriggered;
import io.agenticbox.error.MaxTurnsExceededException;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

/** Rollout identity, payload shape and phase-one prompt rendering. */
class SandboxMemoryRolloutsTest {

    @Test
    void rolloutIdValidationRejectsUnsafeNames() {
        assertEquals("r-1", SandboxMemoryRollouts.validateRolloutId("  r-1 "));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.validateRolloutId("bad/name"));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.validateRolloutId("../escape"));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.validateRolloutId(""));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.validateRolloutId("-leading"));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.validateRolloutId("a".repeat(129)));
    }

    @Test
    void rolloutIdPrefersConversationThenSessionThenGroup() {
        assertEquals("conv", SandboxMemoryRollouts.resolveRolloutId("conv", "sess", "grp", "fallback"));
        assertEquals("sess", SandboxMemoryRollouts.resolveRolloutId(null, "sess", "grp", "fallback"));
        assertEquals("grp", SandboxMemoryRollouts.resolveRolloutId("  ", " ", "grp", "fallback"));
        assertEquals("fallback", SandboxMemoryRollouts.resolveRolloutId(null, null, null, "fallback"));
    }

    @Test
    void slugValidationIsStrict() {
        assertEquals("fix-bot", SandboxMemoryRollouts.normalizeRolloutSlug("fix-bot"));
        assertEquals("fix-bot", SandboxMemoryRollouts.normalizeRolloutSlug("fix-bot.md"));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.normalizeRolloutSlug("Fix Bot"));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.normalizeRolloutSlug("-bad"));
    }

    @Test
    void itemFilterKeepsConversationAndToolItemsOnly() {
        assertFalse(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("role", "system")));
        assertFalse(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("role", "developer")));
        assertTrue(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("role", "user")));
        assertTrue(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("role", "assistant")));
        assertTrue(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("role", "tool")));
        assertFalse(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("type", "reasoning")));
        assertFalse(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("type", "compaction")));
        assertTrue(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("type", "function_call")));
        assertFalse(SandboxMemoryRollouts.shouldIncludeMemoryItem(Map.of("type", "unknown_type")));
        assertFalse(SandboxMemoryRollouts.shouldIncludeMemoryItem("not a map"));

        List<Object> kept = SandboxMemoryRollouts.sanitizeMemoryItems(List.of(
            Map.of("role", "system"), Map.of("role", "user"), Map.of("type", "reasoning")));
        assertEquals(1, kept.size());
    }

    @Test
    void payloadOmitsEmptyInterruptionsAndNullFinalOutput() {
        SandboxMemoryRollouts.RolloutSource source = new SandboxMemoryRollouts.RolloutSource(
            List.of(Map.of("role", "user")), List.of(), List.of(), "other", null, null);

        Map<String, Object> json = SandboxMemoryRollouts.buildPayload(source, "r1").toJson();

        assertEquals("r1", json.get("rollout_id"));
        assertTrue((Boolean) ((Map<?, ?>) json.get("terminal_metadata")).get("has_final_output") == false);
        assertFalse(json.containsKey("interruptions"));
        assertFalse(json.containsKey("final_output"));
        assertTrue(json.get("updated_at") instanceof String text && text.endsWith("Z"));
    }

    @Test
    void payloadIncludesInterruptionsAndFinalOutputWhenPresent() {
        SandboxMemoryRollouts.RolloutSource source = new SandboxMemoryRollouts.RolloutSource(
            List.of(Map.of("role", "user")),
            List.of(Map.of("type", "function_call", "name", "lookup")),
            List.of(Map.of("type", "mcp_approval_request", "id", "ap1")),
            SandboxMemoryRollouts.STEP_FINAL_OUTPUT,
            "done",
            null);

        Map<String, Object> json = SandboxMemoryRollouts.buildPayload(source, "r1").toJson();

        assertEquals(1, ((List<?>) json.get("interruptions")).size());
        assertEquals("done", json.get("final_output"));
        Map<?, ?> metadata = (Map<?, ?>) json.get("terminal_metadata");
        assertEquals("completed", metadata.get("terminal_state"));
        assertEquals(true, metadata.get("has_final_output"));
    }

    @Test
    void terminalStateCoversEveryBranch() {
        assertEquals("interrupted", metadata(new SandboxMemoryRollouts.RolloutSource(
            List.of(), List.of(), List.of(), SandboxMemoryRollouts.STEP_INTERRUPTION, null, null))
            .terminalState().wireValue());
        assertEquals("failed", metadata(new SandboxMemoryRollouts.RolloutSource(
            List.of(), List.of(), List.of(), "other", null, null)).terminalState().wireValue());
        assertEquals("max_turns_exceeded", metadata(new SandboxMemoryRollouts.RolloutSource(
            List.of(), List.of(), List.of(), "other", null, new MaxTurnsExceededException("too many")))
            .terminalState().wireValue());
        assertEquals("guardrail_tripped", metadata(new SandboxMemoryRollouts.RolloutSource(
            List.of(), List.of(), List.of(), "other", null,
            new InputGuardrailTripwireTriggered("trip", null)))
            .terminalState().wireValue());
        assertEquals("cancelled", metadata(new SandboxMemoryRollouts.RolloutSource(
            List.of(), List.of(), List.of(), "other", null, new CancellationException("stop")))
            .terminalState().wireValue());
    }

    @Test
    void exceptionMetadataCarriesTypeAndMessage() {
        MemoryRolloutTerminalMetadata metadata = SandboxMemoryRollouts.terminalMetadataForException(
            new IllegalStateException("boom"));

        assertEquals("failed", metadata.terminalState().wireValue());
        assertEquals("IllegalStateException", metadata.exceptionType());
        assertEquals("boom", metadata.exceptionMessage());
        assertFalse(metadata.hasFinalOutput());
    }

    @Test
    void phaseOnePromptForSingleRecordForwardsTerminalMetadata() {
        String prompt = SandboxMemoryRollouts.renderPhaseOnePrompt(
            "{\"terminal_metadata\":{\"terminal_state\":\"completed\",\"has_final_output\":true}}\n");

        assertTrue(prompt.contains("\"terminal_state\": \"completed\""));
        assertFalse(prompt.contains("segment_count"));
    }

    @Test
    void phaseOnePromptForSeveralRecordsSummarizesSegments() {
        String contents = String.join("\n",
            "{\"terminal_metadata\":{\"terminal_state\":\"interrupted\"}}",
            "{\"terminal_metadata\":{\"terminal_state\":\"completed\"}}");

        String prompt = SandboxMemoryRollouts.renderPhaseOnePrompt(contents);

        assertTrue(prompt.contains("\"segment_count\": 2"));
        assertTrue(prompt.contains("\"interrupted\""));
        assertTrue(prompt.contains("\"completed\""));
        assertTrue(prompt.contains("final_terminal_metadata"));
    }

    @Test
    void phaseOnePromptRejectsEmptyAndMalformedInput() {
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.renderPhaseOnePrompt(" "));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.renderPhaseOnePrompt("\n\n"));
        assertThrows(UserError.class, () -> SandboxMemoryRollouts.renderPhaseOnePrompt("{not json}"));
    }

    @Test
    void payloadSanitizesByteArraysIntoStableJsonShape() {
        Map<String, Object> item = Map.of("role", "user", "payload", new byte[] {1, 2});

        Map<String, Object> json = SandboxMemoryRollouts.buildPayload(
            new SandboxMemoryRollouts.RolloutSource(List.of(item), List.of(), List.of(), "other", null, null),
            "r1").toJson();

        String text = String.valueOf(json.get("input"));
        assertTrue(text.contains("Uint8Array") || text.contains("data"));
    }

    private static MemoryRolloutTerminalMetadata metadata(SandboxMemoryRollouts.RolloutSource source) {
        return SandboxMemoryRollouts.buildPayload(source, "r1").terminalMetadata();
    }
}
