package io.agenticbox.tools.hosted;

import java.util.Objects;

/**
 * A local shell skill, mirroring {@code ShellToolLocalSkill} in src/tool.ts.
 */
public record ShellToolLocalSkill(String name, String description, String path) {
    public ShellToolLocalSkill {
        name = Objects.requireNonNull(name, "name");
        path = Objects.requireNonNull(path, "path");
        description = description == null ? "" : description;
    }
}
