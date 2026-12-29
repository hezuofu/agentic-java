package io.agenticbox.sandbox.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Prompt rendering: templates come from resources, computed parts follow the TS rules. */
class SandboxMemoryPromptsTest {

    @Test
    void memoryReadPromptSubstitutesDirSummaryAndInstructions() {
        String prompt = SandboxMemoryPrompts.renderMemoryReadPrompt("mem", "summary text", true);

        assertTrue(prompt.contains("mem"));
        assertTrue(prompt.contains("summary text"));
        assertTrue(prompt.contains("Memory is writable"));
        assertFalse(prompt.contains("{memory_dir}"));
    }

    @Test
    void readOnlyModeUsesTheShortInstruction() {
        String prompt = SandboxMemoryPrompts.renderMemoryReadPrompt("mem", "", false);

        assertTrue(prompt.contains("Never update memories. You can only read them."));
        assertFalse(prompt.contains("Memory is writable"));
    }

    @Test
    void extractionInstructionsCarryExtraGuidanceOnlyWhenGiven() {
        String plain = SandboxMemoryPrompts.renderRolloutExtractionInstructions(null);
        assertFalse(plain.contains("DEVELOPER-SPECIFIC EXTRA GUIDANCE"));

        String withExtra = SandboxMemoryPrompts.renderRolloutExtractionInstructions("  focus on flaky tests  ");
        assertTrue(withExtra.contains("DEVELOPER-SPECIFIC EXTRA GUIDANCE"));
        assertTrue(withExtra.contains("focus on flaky tests"));
    }

    @Test
    void extractionUserPromptEmbedsMetadataAndRollout() {
        String prompt = SandboxMemoryPrompts.renderRolloutExtractionUserPrompt("{\"a\":1}", "line-1\nline-2");

        assertTrue(prompt.contains("{\"a\":1}"));
        assertTrue(prompt.contains("line-1"));
        assertTrue(prompt.contains("line-2"));
        assertFalse(prompt.contains("{terminal_metadata_json}"));
        assertFalse(prompt.contains("{rollout_contents}"));
    }

    @Test
    void consolidationPromptListsSelectionCountsAndLines() {
        MemorySelectionItem.PhaseTwoInputSelection selection =
            new MemorySelectionItem.PhaseTwoInputSelection(
                List.of(
                    new MemorySelectionItem("r-new", "2026-12-29T00:00:00Z", "p", "s1.md", "completed"),
                    new MemorySelectionItem("r-old", "", "p", "s2.md", "failed")),
                Set.of("r-old"),
                List.of(new MemorySelectionItem("r-gone", "2026-12-01T00:00:00Z", "p", "s3.md", "failed")));

        String prompt = SandboxMemoryPrompts.renderMemoryConsolidationPrompt("memories", selection, null);

        assertTrue(prompt.contains("- selected inputs this run: 2"));
        assertTrue(prompt.contains("- newly added since the last successful Phase 2 run: 1"));
        assertTrue(prompt.contains("- retained from the last successful Phase 2 run: 1"));
        assertTrue(prompt.contains("- removed from the last successful Phase 2 run: 1"));
        assertTrue(prompt.contains("- [added] rollout_id=r-new, rollout_summary_file=s1.md, updated_at=2026-12-29T00:00:00Z"));
        assertTrue(prompt.contains("- [retained] rollout_id=r-old, rollout_summary_file=s2.md, updated_at=unknown"));
        assertTrue(prompt.contains("- rollout_id=r-gone, rollout_summary_file=s3.md, updated_at=2026-12-01T00:00:00Z"));
        assertFalse(prompt.contains("{{ memory_root }}"));
    }

    @Test
    void emptySelectionRendersNoneEntries() {
        String block = SandboxMemoryPrompts.renderPhaseTwoInputSelection(
            new MemorySelectionItem.PhaseTwoInputSelection(List.of(), Set.of(), List.of()));

        assertTrue(block.contains("- selected inputs this run: 0"));
        assertEquals(2, block.split("- none", -1).length - 1);
    }

    @Test
    void truncationKeepsBothEndsAndAddsMarker() {
        String value = "a".repeat(100);

        String truncated = SandboxMemoryPrompts.truncateTextByByteBudget(value, 40, "chars");

        assertTrue(truncated.startsWith("a".repeat(10)));
        assertTrue(truncated.contains("chars truncated"));
        assertTrue(truncated.length() < value.length());
    }

    @Test
    void truncationHandlesZeroBudgetAndShortText() {
        assertEquals("", SandboxMemoryPrompts.truncateTextByByteBudget("", 10, "chars"));
        assertEquals("short", SandboxMemoryPrompts.truncateTextByByteBudget("short", 100, "chars"));
        assertTrue(SandboxMemoryPrompts.truncateTextByByteBudget("abcdef", 0, "chars").startsWith("..."));
    }

    @Test
    void truncationNeverSplitsMultiByteCharacters() {
        String value = "中文中文中文中文";

        String truncated = SandboxMemoryPrompts.truncateTextByByteBudget(value, 13, "tokens");

        assertTrue(truncated.contains("tokens truncated"));
        assertFalse(truncated.contains("\uFFFD"));
    }

    @Test
    void phaseOneTruncationExplainsOmission() {
        String big = "x".repeat((SandboxMemoryPrompts.PHASE_ONE_ROLLOUT_TOKEN_LIMIT
            * SandboxMemoryPrompts.APPROX_BYTES_PER_TOKEN) + 100);

        String wrapped = SandboxMemoryPrompts.truncatePhaseOneRollout(big);

        assertTrue(wrapped.contains("[rollout content omitted:"));
        assertTrue(wrapped.contains("original_chars=" + big.length()));
        assertTrue(wrapped.contains("Do not assume the rendered rollout below is complete."));
        assertEquals("small", SandboxMemoryPrompts.truncatePhaseOneRollout("small"));
    }

    @Test
    void templatesKeepTheirOriginalSectionHeaders() {
        String read = SandboxMemoryPrompts.renderMemoryReadPrompt("mem", "", false);
        String consolidation = SandboxMemoryPrompts.renderMemoryConsolidationPrompt(
            "mem", new MemorySelectionItem.PhaseTwoInputSelection(List.of(), Set.of(), List.of()), null);

        assertTrue(read.startsWith("## Memory"));
        assertTrue(consolidation.contains("Phase 2 (Consolidation)"));
        assertTrue(consolidation.contains("Folder structure"));
    }
}
