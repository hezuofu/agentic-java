package io.agenticbox.sandbox.capabilities;

import io.agenticbox.sandbox.entries.Entry;
import java.util.List;
import java.util.Map;

/** A skill declared inline: its SKILL.md content plus optional scripts/references/assets trees. */
public record SkillDescriptor(
    String name,
    String description,
    String content,
    byte[] binaryContent,
    Map<String, Entry> scripts,
    Map<String, Entry> references,
    Map<String, Entry> assets,
    List<String> compatibility,
    boolean deferred
) {

    public SkillDescriptor {
        scripts = scripts == null ? Map.of() : Map.copyOf(scripts);
        references = references == null ? Map.of() : Map.copyOf(references);
        assets = assets == null ? Map.of() : Map.copyOf(assets);
        compatibility = compatibility == null ? List.of() : List.copyOf(compatibility);
    }

    /** Convenience factory for a text SKILL.md. */
    public static SkillDescriptor of(String name, String description, String content) {
        return new SkillDescriptor(name, description, content, null, null, null, null, null, false);
    }
}
