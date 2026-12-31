package io.agenticbox.sandbox.client;

/**
 * Options for serializing session state, mirroring {@code SandboxSessionSerializationOptions} in
 * {@code client.ts}.
 *
 * <p>The three flags are nullable booleans because TypeScript distinguishes "absent" from
 * {@code false}, and each one changes whether the runtime keeps the live session alive.</p>
 *
 * @param preserveOwnedSession keep the owned session available for a later same-process reuse
 * @param reuseLiveSession reuse an already-live session rather than opening a new one
 * @param willCloseAfterSerialize the runtime closes the owned session once serialization
 *     finishes, so the backend need not keep it reusable
 */
public record SandboxSessionSerializationOptions(Boolean preserveOwnedSession,
                                                Boolean reuseLiveSession,
                                                Boolean willCloseAfterSerialize) {

    public static final SandboxSessionSerializationOptions NONE =
            new SandboxSessionSerializationOptions(null, null, null);

    public static SandboxSessionSerializationOptions preserving() {
        return new SandboxSessionSerializationOptions(true, null, null);
    }

    public boolean preservesOwnedSession() {
        return Boolean.TRUE.equals(preserveOwnedSession);
    }

    public boolean reusesLiveSession() {
        return Boolean.TRUE.equals(reuseLiveSession);
    }

    public boolean closesAfterSerialize() {
        return Boolean.TRUE.equals(willCloseAfterSerialize);
    }
}
