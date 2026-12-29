package io.agenticbox.utils;

import java.util.Objects;

/**
 * Function tool name normalization mirroring {@code toFunctionToolName} in
 * {@code src/utils/tools.ts}. Whitespace and non-alphanumeric characters become
 * underscores; an empty result is rejected.
 */
public final class ToolNames {
    private ToolNames() {}

    /** Converts a string into a valid function tool name. */
    public static String toFunctionToolName(String name) {
        Objects.requireNonNull(name, "name");
        String normalized = name.replaceAll("\\s", "_").replaceAll("[^a-zA-Z0-9]", "_");
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Tool name cannot be empty");
        }
        return normalized;
    }
}
