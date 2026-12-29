package io.agenticbox.sandbox.entries;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * In-container mount strategy with an optional mount pattern. Mirrors
 * {@code InContainerMountStrategy} in entries/types.ts.
 */
public record InContainerMountStrategy(String patternType, Map<String, Object> patternConfig) {

    public InContainerMountStrategy {
        patternConfig = patternConfig == null ? Map.of() : Map.copyOf(patternConfig);
    }

    public static InContainerMountStrategy of() {
        return new InContainerMountStrategy(null, Map.of());
    }

    public MountStrategy toMountStrategy() {
        Map<String, Object> config = new LinkedHashMap<>();
        if (patternType != null && !patternType.isBlank()) {
            Map<String, Object> pattern = new LinkedHashMap<>(patternConfig);
            pattern.put("type", patternType);
            config.put("pattern", Map.copyOf(pattern));
        }
        return new MountStrategy("in_container", Map.copyOf(config));
    }
}
