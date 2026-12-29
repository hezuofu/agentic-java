package io.agenticbox.sandbox.memory;

import io.agenticbox.error.UserError;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Prompt rendering for memory generation, mirroring {@code memory/prompts.ts}.
 *
 * <p>The three large prompt bodies are extracted verbatim from the TypeScript source into classpath
 * resources by {@code tools/extract-memory-prompts.mjs}, so the wording never drifts through manual
 * retyping. Everything computed here (truncation markers, phase-two selection listing, extra-prompt
 * section, placeholder substitution) follows the TS rules.
 */
public final class SandboxMemoryPrompts {

    public static final int APPROX_BYTES_PER_TOKEN = 4;
    public static final int MEMORY_SUMMARY_TOKEN_LIMIT = 15_000;
    public static final int PHASE_ONE_ROLLOUT_TOKEN_LIMIT = 150_000;

    private static final String RESOURCE_ROOT = "/io/agenticbox/sandbox/memory/prompts/";

    private static final Map<String, String> TEMPLATES = loadTemplates();

    private SandboxMemoryPrompts() {}

    /** Renders the memory read prompt, truncating the summary and switching update guidance. */
    public static String renderMemoryReadPrompt(String memoryDir, String memorySummary, boolean liveUpdate) {
        String instructions = liveUpdate
            ? renderTemplate(template("memory_live_update_instructions.md"),
                Map.of("memory_dir", nullToEmpty(memoryDir)))
            : READ_ONLY_INSTRUCTIONS;
        Map<String, String> values = new LinkedHashMap<>();
        values.put("memory_dir", nullToEmpty(memoryDir));
        values.put("memory_update_instructions", instructions);
        values.put("memory_summary",
            truncateTextByApproxTokens(nullToEmpty(memorySummary), MEMORY_SUMMARY_TOKEN_LIMIT));
        return renderTemplate(template("memory_read_prompt.md"), values);
    }

    /** Renders the phase-one system instructions with the optional developer guidance appended. */
    public static String renderRolloutExtractionInstructions(String extraPrompt) {
        return renderTemplate(template("rollout_extraction_instructions.md"),
            Map.of("{{ extra_prompt_section }}", renderExtraPromptSection(extraPrompt)));
    }

    /** Renders the phase-one user message, truncating oversized rollout content. */
    public static String renderRolloutExtractionUserPrompt(String terminalMetadataJson, String rolloutContents) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("terminal_metadata_json", nullToEmpty(terminalMetadataJson));
        values.put("rollout_contents", truncatePhaseOneRollout(nullToEmpty(rolloutContents)));
        return renderTemplate(template("rollout_extraction_user_message.md"), values);
    }

    /** Renders the phase-two consolidation prompt with the selection listing. */
    public static String renderMemoryConsolidationPrompt(
        String memoryRoot, MemorySelectionItem.PhaseTwoInputSelection selection, String extraPrompt
    ) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("{{ memory_root }}", nullToEmpty(memoryRoot));
        values.put("{{ phase_two_input_selection }}", renderPhaseTwoInputSelection(selection));
        values.put("{{ extra_prompt_section }}", renderExtraPromptSection(extraPrompt));
        return renderTemplate(template("memory_consolidation_prompt.md"), values);
    }

    /** The selection block phase two receives, matching the TS line format exactly. */
    public static String renderPhaseTwoInputSelection(MemorySelectionItem.PhaseTwoInputSelection selection) {
        MemorySelectionItem.PhaseTwoInputSelection effective = selection == null
            ? new MemorySelectionItem.PhaseTwoInputSelection(null, null, null)
            : selection;
        int retained = effective.retainedRolloutIds().size();
        int added = effective.selected().size() - retained;
        StringBuilder selectedLines = new StringBuilder();
        if (effective.selected().isEmpty()) {
            selectedLines.append("- none");
        } else {
            for (int index = 0; index < effective.selected().size(); index++) {
                MemorySelectionItem item = effective.selected().get(index);
                boolean isRetained = effective.retainedRolloutIds().contains(item.rolloutId());
                if (index > 0) {
                    selectedLines.append('\n');
                }
                selectedLines.append("- [").append(isRetained ? "retained" : "added")
                    .append("] rollout_id=").append(item.rolloutId())
                    .append(", rollout_summary_file=").append(item.rolloutSummaryFile())
                    .append(", updated_at=").append(blankToUnknown(item.updatedAt()));
            }
        }
        StringBuilder removedLines = new StringBuilder();        if (effective.removed().isEmpty()) {
            removedLines.append("- none");
        } else {
            for (int index = 0; index < effective.removed().size(); index++) {
                MemorySelectionItem item = effective.removed().get(index);
                if (index > 0) {
                    removedLines.append('\n');
                }
                removedLines.append("- rollout_id=").append(item.rolloutId())
                    .append(", rollout_summary_file=").append(item.rolloutSummaryFile())
                    .append(", updated_at=").append(blankToUnknown(item.updatedAt()));
            }
        }
        return String.join("\n",
            "- selected inputs this run: " + effective.selected().size(),
            "- newly added since the last successful Phase 2 run: " + added,
            "- retained from the last successful Phase 2 run: " + retained,
            "- removed from the last successful Phase 2 run: " + effective.removed().size(),
            "",
            "Current selected Phase 1 inputs:",
            selectedLines.toString(),
            "",
            "Removed from the last successful Phase 2 selection:",
            removedLines.toString(),
            "");
    }

    /** Appends the developer guidance block, or nothing when there is no guidance. */
    public static String renderExtraPromptSection(String extraPrompt) {
        String trimmed = extraPrompt == null ? "" : extraPrompt.strip();
        if (trimmed.isEmpty()) {
            return "";
        }
        return "\n" + renderTemplate(template("extra_prompt_section.md"), Map.of("extra_prompt", trimmed));
    }

    /** Truncates phase-one rollout content and explains the omission in the prompt itself. */
    public static String truncatePhaseOneRollout(String value) {
        String truncated = truncateTextByApproxTokens(value, PHASE_ONE_ROLLOUT_TOKEN_LIMIT);
        if (truncated.equals(value)) {
            return value;
        }
        return "\n\n"
            + "[rollout content omitted: this phase-one memory prompt contains a truncated view of "
            + "the saved rollout. original_chars=" + value.length()
            + "; rendered_chars=" + truncated.length()
            + ". Do not assume the rendered rollout below is complete.]"
            + "\n\n" + truncated;
    }

    /** Byte-budget truncation expressed in approximate tokens (4 bytes per token). */
    public static String truncateTextByApproxTokens(String value, int maxTokens) {
        return truncateTextByByteBudget(value, Math.max(0, maxTokens) * APPROX_BYTES_PER_TOKEN, "tokens");
    }

    /**
     * Keeps a prefix and a suffix within the byte budget and replaces the middle with a marker. Cuts
     * fall on code-point boundaries so multi-byte characters are never split.
     */
    public static String truncateTextByByteBudget(String value, int maxBytes, String unit) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        byte[] source = value.getBytes(StandardCharsets.UTF_8);
        if (source.length <= maxBytes) {
            return value;
        }
        if (maxBytes <= 0) {
            return formatTruncationMarker(unit, removedUnits(unit, source.length, 0));
        }
        int leftBudget = maxBytes / 2;
        int rightBudget = maxBytes - leftBudget;
        Split split = splitStringByByteBudget(value, leftBudget, rightBudget);
        int removedBytes = Math.max(0, source.length - maxBytes);
        return new String(source, 0, split.prefixEnd(), StandardCharsets.UTF_8)
            + formatTruncationMarker(unit, removedUnits(unit, removedBytes, split.removedChars()))
            + new String(source, split.suffixStart(), source.length - split.suffixStart(),
                StandardCharsets.UTF_8);
    }

    private record Split(int prefixEnd, int suffixStart, int removedChars) {}

    private static Split splitStringByByteBudget(String value, int beginningBytes, int endBytes) {
        int sourceLength = value.getBytes(StandardCharsets.UTF_8).length;
        int tailStartTarget = Math.max(0, sourceLength - endBytes);
        int prefixEnd = 0;
        int suffixStart = sourceLength;
        int removedChars = 0;
        boolean suffixStarted = false;
        int byteIndex = 0;

        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            int charCount = Character.charCount(codePoint);
            String character = value.substring(offset, offset + charCount);
            int charLength = character.getBytes(StandardCharsets.UTF_8).length;
            int charEnd = byteIndex + charLength;
            offset += charCount;
            if (charEnd <= beginningBytes) {
                prefixEnd = charEnd;
                byteIndex = charEnd;
                continue;
            }
            if (byteIndex >= tailStartTarget) {
                if (!suffixStarted) {
                    suffixStart = byteIndex;
                    suffixStarted = true;
                }
                byteIndex = charEnd;
                continue;
            }
            removedChars++;
            byteIndex = charEnd;
        }
        if (suffixStart < prefixEnd) {
            suffixStart = prefixEnd;
        }
        return new Split(prefixEnd, suffixStart, removedChars);
    }

    private static int removedUnits(String unit, int removedBytes, int removedChars) {
        if ("tokens".equals(unit)) {
            return (int) Math.ceil(Math.max(0, removedBytes) / (double) APPROX_BYTES_PER_TOKEN);
        }
        return Math.max(0, removedChars);
    }

    private static String formatTruncationMarker(String unit, int removedCount) {
        return "..." + removedCount + " " + unit + " truncated...";
    }

    /** Replaces every placeholder occurrence; keys already wrapped in braces are used as-is. */
    public static String renderTemplate(String template, Map<String, String> values) {
        String result = template;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String placeholder = entry.getKey().startsWith("{") ? entry.getKey() : "{" + entry.getKey() + "}";
            result = result.replace(placeholder, entry.getValue() == null ? "" : entry.getValue());
        }
        return result;
    }

    private static String template(String file) {
        String body = TEMPLATES.get(file);
        if (body == null) {
            throw new UserError("Missing memory prompt resource: " + file);
        }
        return body;
    }

    private static Map<String, String> loadTemplates() {
        String[] files = {
            "memory_read_prompt.md",
            "rollout_extraction_instructions.md",
            "rollout_extraction_user_message.md",
            "memory_consolidation_prompt.md",
            "extra_prompt_section.md",
            "memory_live_update_instructions.md",
        };
        Map<String, String> loaded = new LinkedHashMap<>();
        for (String file : files) {
            try (InputStream stream = SandboxMemoryPrompts.class.getResourceAsStream(RESOURCE_ROOT + file)) {
                if (stream == null) {
                    continue;
                }
                loaded.put(file, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException error) {
                throw new IllegalStateException("Failed to read memory prompt resource " + file, error);
            }
        }
        return Map.copyOf(loaded);
    }

    private static final String READ_ONLY_INSTRUCTIONS = "Never update memories. You can only read them.";

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String blankToUnknown(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }
}
