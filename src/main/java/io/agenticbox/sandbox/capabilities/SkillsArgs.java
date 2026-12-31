package io.agenticbox.sandbox.capabilities;

import io.agenticbox.sandbox.entries.Entry;
import java.util.List;

/**
 * Arguments for the skills capability, mirroring {@code SkillsArgs} in
 * {@code sandbox/capabilities/skills.ts}: either inline descriptors, an entry that already holds the
 * skill tree, or a lazy directory source, plus an optional precomputed index and destination path.
 */
public record SkillsArgs(
    List<SkillDescriptor> skills,
    Entry from,
    LocalDirLazySkillSource lazyFrom,
    List<SkillIndexEntry> index,
    String skillsPath
) {

    public SkillsArgs {
        skills = skills == null ? List.of() : List.copyOf(skills);
        index = index == null ? null : List.copyOf(index);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private List<SkillDescriptor> skills;
        private Entry from;
        private LocalDirLazySkillSource lazyFrom;
        private List<SkillIndexEntry> index;
        private String skillsPath;

        public Builder skills(List<SkillDescriptor> skills) {
            this.skills = skills;
            return this;
        }

        public Builder from(Entry from) {
            this.from = from;
            return this;
        }

        public Builder lazyFrom(LocalDirLazySkillSource lazyFrom) {
            this.lazyFrom = lazyFrom;
            return this;
        }

        public Builder index(List<SkillIndexEntry> index) {
            this.index = index;
            return this;
        }

        public Builder skillsPath(String skillsPath) {
            this.skillsPath = skillsPath;
            return this;
        }

        public SkillsArgs build() {
            return new SkillsArgs(skills, from, lazyFrom, index, skillsPath);
        }
    }
}
