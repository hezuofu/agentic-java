package io.agenticbox.sandbox.capabilities;

import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.List;
import java.util.function.BiFunction;

/**
 * A skill directory that is only indexed, not materialized: the agent calls {@code load_skill} to
 * stage one skill into the workspace. Mirrors {@code LocalDirLazySkillSource}.
 */
public record LocalDirLazySkillSource(
    Entry source,
    List<SkillIndexEntry> index,
    BiFunction<Manifest, String, List<SkillIndexEntry>> getIndex
) {

    public LocalDirLazySkillSource {
        index = index == null ? null : List.copyOf(index);
    }

    public static LocalDirLazySkillSource of(Entry source) {
        return new LocalDirLazySkillSource(source, null, null);
    }

    public static LocalDirLazySkillSource of(Entry source, List<SkillIndexEntry> index) {
        return new LocalDirLazySkillSource(source, index, null);
    }
}
