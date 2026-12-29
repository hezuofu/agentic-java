package io.agenticbox.sandbox.memory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One JSONL record of a memory rollout. Mirrors {@code SandboxMemoryRolloutPayload} in
 * {@code memory/rollouts.ts}: {@code interruptions} and {@code final_output} are omitted when absent
 * rather than written as null.
 */
public record MemoryRolloutPayload(
    String updatedAt,
    String rolloutId,
    Object input,
    Object generatedItems,
    List<Object> interruptions,
    MemoryRolloutTerminalMetadata terminalMetadata,
    Object finalOutput
) {

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("updated_at", updatedAt);
        json.put("rollout_id", rolloutId);
        json.put("input", input);
        json.put("generated_items", generatedItems);
        if (interruptions != null && !interruptions.isEmpty()) {
            json.put("interruptions", List.copyOf(interruptions));
        }
        json.put("terminal_metadata", terminalMetadata.toJson());
        if (finalOutput != null) {
            json.put("final_output", finalOutput);
        }
        return json;
    }
}
