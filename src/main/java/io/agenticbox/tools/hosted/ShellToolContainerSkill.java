package io.agenticbox.tools.hosted;

import java.util.Objects;

/**
 * A container skill, mirroring {@code ShellToolContainerSkill} in src/tool.ts
 * ({@code skill_reference} or {@code inline}).
 */
public sealed interface ShellToolContainerSkill {
    record SkillReference(String skillId, String version) implements ShellToolContainerSkill {
        public SkillReference {
            skillId = Objects.requireNonNull(skillId, "skillId");
        }
        public SkillReference(String skillId) {
            this(skillId, null);
        }
    }

    record Inline(String name, String description, ShellToolInlineSkillSource source) implements ShellToolContainerSkill {
        public Inline {
            name = Objects.requireNonNull(name, "name");
            source = Objects.requireNonNull(source, "source");
            description = description == null ? "" : description;
        }
    }
}
