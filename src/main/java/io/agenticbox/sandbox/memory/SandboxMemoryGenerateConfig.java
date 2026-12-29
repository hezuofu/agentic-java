package io.agenticbox.sandbox.memory;

import io.agenticbox.sandbox.shared.StableJson;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Memory generation settings, mirroring {@code Memory.generate} in {@code capabilities/memory.ts}.
 * A {@code null} value means generation is disabled.
 *
 * @param phaseOneModel model used to extract per-rollout artifacts
 * @param phaseTwoModel model used to consolidate raw memories
 * @param extraPrompt extra instructions appended to both phases
 * @param maxRawMemoriesForConsolidation consolidation cap, defaults to 256 when null
 * @param phaseTwoMaxTurns turn budget for phase two, defaults to 500 when null
 */
public record SandboxMemoryGenerateConfig(
    String phaseOneModel,
    String phaseTwoModel,
    String extraPrompt,
    Integer maxRawMemoriesForConsolidation,
    Integer phaseTwoMaxTurns
) {

    public static final int DEFAULT_CONSOLIDATION_LIMIT = 256;
    public static final int DEFAULT_PHASE_TWO_MAX_TURNS = 500;

    public int consolidationLimit() {
        return maxRawMemoriesForConsolidation == null
            ? DEFAULT_CONSOLIDATION_LIMIT
            : maxRawMemoriesForConsolidation;
    }

    public int phaseTwoTurns() {
        return phaseTwoMaxTurns == null ? DEFAULT_PHASE_TWO_MAX_TURNS : phaseTwoMaxTurns;
    }

    /**
     * Stable signature used to refuse two different generation configs on one session and layout.
     * Key order is normalized by {@link StableJson}, so equal configs always produce equal text.
     */
    public String signature() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("phaseOneModel", phaseOneModel);
        json.put("phaseTwoModel", phaseTwoModel);
        json.put("extraPrompt", extraPrompt);
        json.put("maxRawMemoriesForConsolidation", maxRawMemoriesForConsolidation);
        json.put("phaseTwoMaxTurns", phaseTwoMaxTurns);
        return StableJson.stringify(json);
    }
}
