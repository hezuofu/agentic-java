package io.agenticbox.sandbox.capabilities;

/** One row of the skill index: name, description and optional manifest-relative path. */
public record SkillIndexEntry(String name, String description, String path) {

    public SkillIndexEntry {
        description = description == null ? "" : description;
    }

    public SkillIndexEntry(String name, String description) {
        this(name, description, null);
    }
}
