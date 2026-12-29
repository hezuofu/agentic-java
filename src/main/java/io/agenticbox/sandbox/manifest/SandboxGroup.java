package io.agenticbox.sandbox.manifest;

import java.util.List;

/**
 * A sandbox group. Mirrors {@code SandboxGroup} in {@code sandbox/users.ts} — a name plus an
 * optional member list — together with the {@code gid}/{@code description} the JVM manifest records
 * already carry.
 *
 * <p>{@code users} stays {@code null} when the group was declared without members, so serialization
 * can keep the "absent" distinction the TypeScript shape has.
 */
public record SandboxGroup(String name, Integer gid, String description, List<SandboxUser> users) {

    public SandboxGroup {
        users = users == null ? null : List.copyOf(users);
    }

    /** Group declared without an explicit member list. */
    public SandboxGroup(String name, Integer gid, String description) {
        this(name, gid, description, null);
    }

    public static Builder builder(String name) {
        return new Builder(name);
    }

    public static final class Builder {
        private final String name;
        private Integer gid;
        private String description;
        private List<SandboxUser> users;

        private Builder(String name) {
            this.name = name;
        }

        public Builder gid(Integer gid) {
            this.gid = gid;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public Builder users(List<SandboxUser> users) {
            this.users = users;
            return this;
        }

        public SandboxGroup build() {
            return new SandboxGroup(name, gid, description, users);
        }
    }
}
