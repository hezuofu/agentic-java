package io.agenticbox.sandbox.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.error.InputGuardrailTripwireTriggered;
import io.agenticbox.error.MaxTurnsExceededException;
import io.agenticbox.error.OutputGuardrailTripwireTriggered;
import io.agenticbox.error.ToolInputGuardrailTripwireTriggered;
import io.agenticbox.error.ToolOutputGuardrailTripwireTriggered;
import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.shared.StableJson;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rollout identity, payload construction and phase-one prompt rendering, mirroring
 * {@code memory/rollouts.ts}.
 *
 * <p>The JVM runner does not expose its private run state, so callers hand in a
 * {@link RolloutSource} snapshot instead. Everything derived from that snapshot (item filtering,
 * terminal state, prompt rendering) matches the TS rules.
 */
public final class SandboxMemoryRollouts {

    private static final Pattern ROLLOUT_ID = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");
    private static final Pattern ROLLOUT_SLUG = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,79}$");

    private static final Set<String> EXCLUDED_TYPES = Set.of(
        "compaction", "image_generation_call", "reasoning");
    private static final Set<String> INCLUDED_TYPES = Set.of(
        "apply_patch_call", "apply_patch_call_output", "computer_call", "computer_call_output",
        "custom_tool_call", "custom_tool_call_output", "function_call", "function_call_output",
        "function_call_result", "hosted_tool_call", "local_shell_call", "local_shell_call_output",
        "mcp_approval_request", "mcp_approval_response", "mcp_call", "program", "program_output",
        "shell_call", "shell_call_output", "tool_search_call", "tool_search_output",
        "web_search_call");

    private static final DateTimeFormatter TIMESTAMP =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private static final ObjectMapper JSON = new ObjectMapper();

    private SandboxMemoryRollouts() {}

    /**
     * A snapshot of what the runner did in one turn. Stands in for the pieces of TS {@code RunState}
     * that the payload needs.
     *
     * @param originalInput items the turn started with
     * @param generatedItems items the model produced
     * @param interruptions approval requests that interrupted the turn
     * @param currentStepType {@code next_step_final_output}, {@code next_step_interruption} or anything else
     * @param currentStepOutput the final output when the step was final output
     * @param exception the exception that ended the turn, or null
     */
    public record RolloutSource(
        List<?> originalInput,
        List<?> generatedItems,
        List<?> interruptions,
        String currentStepType,
        Object currentStepOutput,
        Throwable exception
    ) {}

    public static final String STEP_FINAL_OUTPUT = "next_step_final_output";
    public static final String STEP_INTERRUPTION = "next_step_interruption";

    /** Validates a rollout id, which becomes a file name. */
    public static String validateRolloutId(String value) {
        String normalized = value == null ? "" : value.strip();
        if (!ROLLOUT_ID.matcher(normalized).matches()) {
            throw new UserError(
                "Sandbox memory rollout ID must be a file-safe ID containing only letters, numbers, "
                    + "'.', '_', or '-'.");
        }
        return normalized;
    }

    /**
     * First non-empty id of conversation, sdk session, group, then the fallback. Mirrors
     * {@code resolveMemoryRolloutId}.
     */
    public static String resolveRolloutId(
        String conversationId, String sdkSessionId, String groupId, String fallbackId
    ) {
        String chosen = firstNonBlank(conversationId, sdkSessionId, groupId, fallbackId);
        return validateRolloutId(chosen);
    }

    /** Strict slug validation used before a slug reaches a file name. */
    public static String normalizeRolloutSlug(String value) {
        String trimmed = value == null ? "" : value.strip();
        String slug = trimmed.endsWith(".md") ? trimmed.substring(0, trimmed.length() - 3) : trimmed;
        if (!ROLLOUT_SLUG.matcher(slug).matches()) {
            throw new UserError("Invalid rollout_slug: " + value);
        }
        return slug;
    }

    /** Builds the JSONL payload for one rollout, applying the item filter and terminal-state rules. */
    public static MemoryRolloutPayload buildPayload(RolloutSource source, String rolloutId) {
        if (source == null) {
            throw new IllegalArgumentException("rollout payload requires a source snapshot");
        }
        Object finalOutput = finalOutputFor(source);
        List<Object> interruptions = new ArrayList<>();
        if (source.interruptions() != null) {
            for (Object item : source.interruptions()) {
                interruptions.add(sanitizeForMemoryJson(item));
            }
        }
        return new MemoryRolloutPayload(
            utcTimestamp(),
            validateRolloutId(rolloutId),
            sanitizeForMemoryJson(sanitizeMemoryItems(source.originalInput())),
            sanitizeForMemoryJson(sanitizeMemoryItems(source.generatedItems())),
            interruptions,
            terminalMetadataFor(source, finalOutput),
            finalOutput == null ? null : sanitizeForMemoryJson(finalOutput)
        );
    }

    /** Drops developer/system messages and non-conversation item types the memory agents ignore. */
    public static List<Object> sanitizeMemoryItems(List<?> items) {
        List<Object> kept = new ArrayList<>();
        if (items == null) {
            return kept;
        }
        for (Object item : items) {
            if (shouldIncludeMemoryItem(item)) {
                kept.add(item);
            }
        }
        return kept;
    }

    /** Same inclusion rules as TS {@code shouldIncludeMemoryItem}. */
    public static boolean shouldIncludeMemoryItem(Object item) {
        if (!(item instanceof Map<?, ?> map)) {
            return false;
        }
        Object role = map.get("role");
        if ("developer".equals(role) || "system".equals(role)) {
            return false;
        }
        if ("assistant".equals(role) || "tool".equals(role) || "user".equals(role)) {
            return true;
        }
        Object type = map.get("type");
        if (!(type instanceof String typeText)) {
            return false;
        }
        if (EXCLUDED_TYPES.contains(typeText)) {
            return false;
        }
        return INCLUDED_TYPES.contains(typeText);
    }

    /**
     * Renders the terminal metadata summary the phase-one prompt embeds. A single record forwards its
     * own {@code terminal_metadata}; several records summarize the segment chain.
     */
    public static String renderPhaseOnePrompt(String rolloutContents) {
        if (rolloutContents == null || rolloutContents.isBlank()) {
            throw new UserError("rollout_contents must contain at least one JSONL record");
        }
        List<Map<String, Object>> payloads = new ArrayList<>();
        for (String line : rolloutContents.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            payloads.add(parseLine(line));
        }
        if (payloads.isEmpty()) {
            throw new UserError("rollout_contents must contain at least one JSONL record");
        }
        Map<String, Object> last = payloads.get(payloads.size() - 1);
        Object summary;
        if (payloads.size() == 1) {
            summary = last.getOrDefault("terminal_metadata", Map.of());
        } else {
            List<Object> states = new ArrayList<>();
            for (Map<String, Object> payload : payloads) {
                Object terminal = payload.get("terminal_metadata");
                if (terminal instanceof Map<?, ?> terminalMap) {
                    Object state = terminalMap.get("terminal_state");
                    states.add(state == null ? "unknown" : state);
                } else {
                    states.add("unknown");
                }
            }
            Map<String, Object> combined = new LinkedHashMap<>();
            combined.put("segment_count", payloads.size());
            combined.put("final_terminal_metadata", last.getOrDefault("terminal_metadata", Map.of()));
            combined.put("terminal_states", states);
            summary = combined;
        }
        return StableJson.prettyStringify(summary);
    }

    private static Map<String, Object> parseLine(String line) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = JSON.readValue(line, Map.class);
            return parsed;
        } catch (com.fasterxml.jackson.core.JacksonException error) {
            throw new UserError("rollout_contents contains a line that is not valid JSON.");
        }
    }

    private static Object finalOutputFor(RolloutSource source) {
        if (!STEP_FINAL_OUTPUT.equals(source.currentStepType())) {
            return null;
        }
        return source.currentStepOutput();
    }

    private static MemoryRolloutTerminalMetadata terminalMetadataFor(
        RolloutSource source, Object finalOutput
    ) {
        if (finalOutput != null) {
            return new MemoryRolloutTerminalMetadata(
                MemoryRolloutTerminalMetadata.TerminalState.COMPLETED, null, null, true);
        }
        if (STEP_INTERRUPTION.equals(source.currentStepType())) {
            return new MemoryRolloutTerminalMetadata(
                MemoryRolloutTerminalMetadata.TerminalState.INTERRUPTED, null, null, false);
        }
        if (source.exception() != null) {
            return terminalMetadataForException(source.exception());
        }
        return new MemoryRolloutTerminalMetadata(
            MemoryRolloutTerminalMetadata.TerminalState.FAILED, null, null, false);
    }

    static MemoryRolloutTerminalMetadata terminalMetadataForException(Throwable exception) {
        String typeName = exception.getClass().getSimpleName();
        MemoryRolloutTerminalMetadata.TerminalState state =
            MemoryRolloutTerminalMetadata.TerminalState.FAILED;
        if (exception instanceof MaxTurnsExceededException) {
            state = MemoryRolloutTerminalMetadata.TerminalState.MAX_TURNS_EXCEEDED;
        } else if (exception instanceof InputGuardrailTripwireTriggered
            || exception instanceof OutputGuardrailTripwireTriggered
            || exception instanceof ToolInputGuardrailTripwireTriggered
            || exception instanceof ToolOutputGuardrailTripwireTriggered
            || typeName.contains("Guardrail")) {
            state = MemoryRolloutTerminalMetadata.TerminalState.GUARDRAIL_TRIPPED;
        } else if (exception instanceof java.util.concurrent.CancellationException
            || typeName.equals("AbortError") || typeName.equals("CancelledError")) {
            state = MemoryRolloutTerminalMetadata.TerminalState.CANCELLED;
        }
        String message = exception.getMessage();
        return new MemoryRolloutTerminalMetadata(
            state, typeName, message == null || message.isEmpty() ? null : message, false);
    }

    private static Object sanitizeForMemoryJson(Object value) {
        try {
            String serialized = StableJson.stringify(value);
            if ("null".equals(serialized)) {
                return null;
            }
            return JSON.readValue(serialized, Object.class);
        } catch (com.fasterxml.jackson.core.JacksonException | RuntimeException error) {
            return String.valueOf(value);
        }
    }

    private static String utcTimestamp() {
        return TIMESTAMP.format(Instant.now());
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    /** Convenience for tests and diagnostics: the included item types, in the TS order. */
    public static Set<String> includedItemTypes() {
        return new LinkedHashSet<>(List.of(
            "apply_patch_call", "apply_patch_call_output", "computer_call", "computer_call_output",
            "custom_tool_call", "custom_tool_call_output", "function_call", "function_call_output",
            "function_call_result", "hosted_tool_call", "local_shell_call", "local_shell_call_output",
            "mcp_approval_request", "mcp_approval_response", "mcp_call", "program", "program_output",
            "shell_call", "shell_call_output", "tool_search_call", "tool_search_output",
            "web_search_call"));
    }
}
