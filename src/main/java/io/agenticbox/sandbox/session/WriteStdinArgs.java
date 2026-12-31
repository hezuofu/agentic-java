package io.agenticbox.sandbox.session;

/**
 * Arguments for writing to a PTY session. Mirrors {@code WriteStdinArgs} in
 * {@code sandbox/session.ts}.
 *
 * @param sessionId identifier of the PTY session returned by an earlier exec
 * @param chars characters to write; the reference treats an omitted value as "no characters"
 * @param yieldTimeMs how long the backend may wait for output before returning
 * @param maxOutputTokens cap on the returned output size
 */
public record WriteStdinArgs(long sessionId, String chars, Integer yieldTimeMs,
                            Integer maxOutputTokens) {

    public WriteStdinArgs {
        if (sessionId < 0) {
            throw new IllegalArgumentException("sessionId must not be negative");
        }
    }

    /** Writes nothing, only yields for more output. */
    public static WriteStdinArgs of(long sessionId) {
        return new WriteStdinArgs(sessionId, null, null, null);
    }

    /** Writes {@code chars} to the session. */
    public static WriteStdinArgs of(long sessionId, String chars) {
        return new WriteStdinArgs(sessionId, chars, null, null);
    }

    /** True when the caller actually sends characters. */
    public boolean hasChars() {
        return chars != null && !chars.isEmpty();
    }
}
