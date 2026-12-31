package io.agenticbox.sandbox.client;

/**
 * Unix-local file IO protection policy. Mirrors {@code LocalFileIOProtection} in
 * {@code sandbox/sandboxes/shared/unixLocalFiles.ts}: {@code 'auto' | 'required' | 'off'}.
 */
public enum LocalFileIoProtection {
    /** Probe native file IO and fall back to the portable path when it is unavailable. */
    AUTO("auto"),
    /** Fail instead of falling back when native file IO is unavailable. */
    REQUIRED("required"),
    /** Never use native file IO. */
    OFF("off");

    private final String wireValue;

    LocalFileIoProtection(String wireValue) {
        this.wireValue = wireValue;
    }

    /** The TypeScript string value. */
    public String wireValue() {
        return wireValue;
    }

    /** Parses a wire value; null and unrecognised input fall back to {@link #AUTO}. */
    public static LocalFileIoProtection fromWireValue(String value) {
        if (value == null) {
            return AUTO;
        }
        for (LocalFileIoProtection protection : values()) {
            if (protection.wireValue.equals(value)) {
                return protection;
            }
        }
        return AUTO;
    }
}
