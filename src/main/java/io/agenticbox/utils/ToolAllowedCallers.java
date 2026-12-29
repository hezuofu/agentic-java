package io.agenticbox.utils;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;

/**
 * Canonicalization of tool {@code allowedCallers} mirroring {@code normalizeToolAllowedCallers}
 * in {@code src/utils/toolCallers.ts}. A non-null input must be a non-empty list without
 * duplicates; the TS string caller type maps to the {@link Model.ToolAllowedCaller} enum.
 */
public final class ToolAllowedCallers {
    private ToolAllowedCallers() {}

    /** Validates and returns an immutable, de-duplicated caller list (or {@code null}). */
    public static List<Model.ToolAllowedCaller> normalize(
            List<Model.ToolAllowedCaller> allowedCallers, String toolName) {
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
}
