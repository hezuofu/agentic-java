package io.agenticbox.sandbox.session;

/** A directory listing entry. Mirrors {@code SandboxDirectoryEntry}. */
public record SandboxDirectoryEntry(String name, String path, String type) {

    public static SandboxDirectoryEntry of(String name, String path, Type type) {
        return new SandboxDirectoryEntry(name, path, type.wireValue);
    }

    public enum Type {
        FILE("file"),
        DIR("dir"),
        OTHER("other");

        private final String wireValue;

        Type(String wireValue) {
            this.wireValue = wireValue;
        }

        public String wireValue() {
            return wireValue;
        }
    }
}
