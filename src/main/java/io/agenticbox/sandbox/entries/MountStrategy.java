package io.agenticbox.sandbox.entries;

import java.util.Map;

/**
 * Mount strategy descriptor. Mirrors {@code MountStrategy} in entries/types.ts.
 * The strategy {@code type} is one of {@code in_container}, {@code docker_volume},
 * {@code local_bind}, or a provider-specific type; {@code config} holds
 * pattern/driver options.
 */
public record MountStrategy(String type, Map<String, Object> config) {

    public String patternType() {
        if (config == null) {
            return null;
        }
        Object pattern = config.get("pattern");
        if (pattern instanceof Map<?, ?> map) {
            Object patternType = map.get("type");
            return patternType instanceof String s ? s : null;
        }
        return null;
    }
}
