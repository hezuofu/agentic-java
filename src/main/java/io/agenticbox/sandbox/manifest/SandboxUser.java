package io.agenticbox.sandbox.manifest;

/** A sandbox user. Mirrors {@code SandboxUser}. */
public record SandboxUser(String name, Integer uid, Integer gid, String description) {

    public static Builder builder(String name) {
        return new Builder(name);
    }

    public static final class Builder {
        private final String name;
        private Integer uid;
        private Integer gid;
        private String description;

        private Builder(String name) {
            this.name = name;
        }

        public Builder uid(Integer uid) {
            this.uid = uid;
            return this;
        }

        public Builder gid(Integer gid) {
            this.gid = gid;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public SandboxUser build() {
            return new SandboxUser(name, uid, gid, description);
        }
    }
}
