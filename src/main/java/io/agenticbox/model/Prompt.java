package io.agenticbox.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reference to a prompt template and its variables. Mirrors {@code Prompt} in
 * {@code model.ts}.
 *
 * <p>In TypeScript the variable map is
 * {@code {[key: string]: string | InputText | InputImage | InputFile}}; Java
 * keeps the values as {@code Object} and validates only the template id and
 * version, leaving the per-value encoding to the adapter that knows the
 * provider's prompt format.</p>
 *
 * @param promptId unique identifier of the prompt template
 * @param version optional template version, {@code null} for the provider default
 * @param variables variables substituted into the template; never {@code null}
 */
public record Prompt(String promptId, String version, Map<String, Object> variables) {

    public Prompt {
        if (promptId == null || promptId.isBlank()) {
            throw new IllegalArgumentException("Prompt promptId must be non-empty.");
        }
        if (version != null && version.isBlank()) {
            throw new IllegalArgumentException("Prompt version must be non-empty when provided.");
        }
        variables = variables == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(variables));
    }

    public Prompt(String promptId) {
        this(promptId, null, Map.of());
    }

    public Prompt(String promptId, String version) {
        this(promptId, version, Map.of());
    }

    /** Returns a copy with an extra variable; the receiver is unchanged. */
    public Prompt withVariable(String name, Object value) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Prompt variable name must be non-empty.");
        }
        Map<String, Object> next = new LinkedHashMap<>(variables);
        next.put(name, value);
        return new Prompt(promptId, version, next);
    }

    /** Returns a copy with additional variables; the receiver is unchanged. */
    public Prompt withVariables(Map<String, Object> additional) {
        if (additional == null || additional.isEmpty()) {
            return this;
        }
        Map<String, Object> next = new LinkedHashMap<>(variables);
        next.putAll(additional);
        return new Prompt(promptId, version, next);
    }
}
