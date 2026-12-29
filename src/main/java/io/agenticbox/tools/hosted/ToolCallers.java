package io.agenticbox.tools.hosted;

import io.agenticbox.error.UserError;
import java.util.List;

/**
 * Canonicalization of hosted tool {@code allowedCallers}, mirroring
 * {@code normalizeToolAllowedCallers} in src/utils/toolCallers.ts. A
 * {@code null} input is treated as "unspecified" and normalized to {@code null}
 * (the "absent" sentinel); a non-null input must be non-empty and contain no
 * duplicates.
 */
public final class ToolCallers {
    private ToolCallers() {}

    public static List<ToolAllowedCaller> normalize(List<ToolAllowedCaller> allowedCallers, String toolName) {
        if (allowedCallers == null) {
            return null;
        }
        if (allowedCallers.isEmpty()) {
            throw new UserError(
                    "Tool '" + toolName + "' allowedCallers must contain at least one caller.");
        }
        if (allowedCallers.stream().distinct().count() != allowedCallers.size()) {
            throw new UserError(
                    "Tool '" + toolName + "' allowedCallers must not contain duplicate callers.");
        }
        return List.copyOf(allowedCallers);
    }

    /** Returns the caller list or {@link List#of()} when unspecified. */
    public static List<ToolAllowedCaller> orEmpty(List<ToolAllowedCaller> allowedCallers) {
        return allowedCallers == null ? List.of() : allowedCallers;
    }
}
