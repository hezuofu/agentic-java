package io.agenticbox.sandbox.manifest;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Normalizes the accepted environment entry shapes into {@link Environment}.
 * Mirrors the {@code EnvEntry} union and the {@code ManifestEnvironment} record in
 * {@code sandbox/manifest.ts}.
 *
 * <p>TypeScript accepts five shapes per entry:
 * {@code string | EnvResolver | EnvValue | Environment | SerializedEnvValueReference}.
 * Java's {@code Manifest.Builder.environment(...)} takes a
 * {@code Map<String, Environment>}, so the union is collapsed here rather than at
 * the builder: one place decides what a string means (a static value) and what a
 * resolver means (a lazily resolved value).</p>
 */
public final class EnvEntries {

    private EnvEntries() {}

    /**
     * Normalizes one entry:
     *
     * <ul>
     *   <li>{@code String} → a static {@code Environment};</li>
     *   <li>{@code Environment} → returned as-is (no copy: it may be a reference);</li>
     *   <li>{@code Supplier<String>} → a resolver-backed {@code Environment};</li>
     *   <li>a map with {@code type} → parsed through the reference registry, which
     *       rejects unknown types;</li>
     *   <li>a map with {@code value} → the {@code EnvValue} shape, honouring
     *       {@code ephemeral} / {@code description} and a {@code resolve} supplier.</li>
     * </ul>
     *
     * @throws IllegalArgumentException for {@code null}, a blank string key or any
     *     other shape
     */
    public static Environment normalizeEntry(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("Manifest environment value must not be null.");
        }
        if (value instanceof Environment environment) {
            return environment;
        }
        if (value instanceof String text) {
            return Environment.of(text);
        }
        if (value instanceof Supplier<?> resolver) {
            return Environment.resolved(castResolver(resolver));
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> record = stringKeyed(map);
            if (record.containsKey("type")) {
                return EnvValueReferences.parse(record);
            }
            if (record.containsKey("value")) {
                Object raw = record.get("value");
                String text = raw == null ? "" : String.valueOf(raw);
                Supplier<String> resolver = record.get("resolve") instanceof Supplier<?> candidate
                        ? castResolver(candidate)
                        : null;
                boolean ephemeral = Boolean.TRUE.equals(record.get("ephemeral"));
                String description = record.get("description") instanceof String text2 ? text2 : null;
                return new Environment(text, resolver, ephemeral, description);
            }
        }
        throw new IllegalArgumentException(
                "Manifest environment value must be a string, an Environment, a resolver or a "
                        + "serialized entry, got " + value.getClass().getName());
    }

    /** Normalizes every entry, preserving iteration order. */
    public static Map<String, Environment> normalizeEnvironment(Map<String, ?> environment) {
        if (environment == null || environment.isEmpty()) {
            return Map.of();
        }
        Map<String, Environment> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : environment.entrySet()) {
            String name = entry.getKey();
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("Manifest environment name must be non-empty.");
            }
            normalized.put(name, normalizeEntry(entry.getValue()));
        }
        return normalized;
    }

    private static Map<String, Object> stringKeyed(Map<?, ?> map) {
        Map<String, Object> record = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException(
                        "Manifest environment record keys must be strings, got " + entry.getKey());
            }
            record.put(key, entry.getValue());
        }
        return record;
    }

    private static Supplier<String> castResolver(Supplier<?> resolver) {
        return () -> {
            Object resolved = resolver.get();
            return resolved == null ? "" : String.valueOf(resolved);
        };
    }
}
