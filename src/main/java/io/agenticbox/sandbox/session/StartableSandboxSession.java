package io.agenticbox.sandbox.session;

/**
 * Optional boot hook a sandbox session can expose. Mirrors the {@code start} and {@code running}
 * members of {@code SandboxSessionLike} in {@code sandbox/session.ts}: the runtime calls
 * {@link #start(String)} before using a session that was created but never booted, and uses
 * {@link #running()} to skip that call when the backend is already up.
 *
 * <p>{@code running()} returns {@link Boolean} rather than {@code boolean} on purpose: {@code null}
 * means "cannot tell", and the runtime then issues the start call instead of assuming the session is
 * live. A wrong "already running" guess would hand tools a closed container.</p>
 */
public interface StartableSandboxSession extends SandboxSession {

    /** Starts the underlying sandbox. Must be idempotent when the caller asks for that. */
    void start(String reason);

    /** {@code TRUE} when the sandbox is known to be up, {@code null} when it cannot be determined. */
    default Boolean running() {
        return null;
    }
}
