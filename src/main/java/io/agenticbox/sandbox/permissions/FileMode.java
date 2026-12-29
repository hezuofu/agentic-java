package io.agenticbox.sandbox.permissions;

/** Unix permission bit masks. Mirrors {@code FileMode} in permissions.ts. */
public enum FileMode {
    ALL(0b111),
    NONE(0),
    READ(1 << 2),
    WRITE(1 << 1),
    EXEC(1);

    private final int bits;

    FileMode(int bits) {
        this.bits = bits;
    }

    public int bits() {
        return bits;
    }
}
