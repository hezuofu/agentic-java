package io.agenticbox.sandbox.session;

import java.util.List;

/**
 * Version constants for the persisted sandbox session state. Mirrors
 * {@code SANDBOX_SESSION_STATE_VERSION} / {@code SUPPORTED_SANDBOX_SESSION_STATE_VERSIONS} in
 * {@code sandbox/session.ts}. The current version is 6; states written by versions 1..6 must still
 * be readable.
 */
public final class SandboxSessionStateVersions {

    /** Version written by this implementation. */
    public static final int CURRENT = 6;

    /** Versions this implementation can still deserialize. */
    public static final List<Integer> SUPPORTED = List.of(1, 2, 3, 4, 5, CURRENT);

    private SandboxSessionStateVersions() {}

    public static boolean isSupported(int version) {
        return SUPPORTED.contains(version);
    }

    public static int requireSupported(int version, String source) {
        if (!isSupported(version)) {
            throw new IllegalArgumentException(
                source + " uses unsupported sandbox session state version " + version
                    + " (supported: " + SUPPORTED + ")"
            );
        }
        return version;
    }
}
