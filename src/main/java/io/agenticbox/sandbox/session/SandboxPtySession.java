package io.agenticbox.sandbox.session;

/**
 * Optional PTY hook of a sandbox session, mirroring the optional {@code writeStdin} method on
 * {@code SandboxSessionLike}.
 *
 * <p>The JVM port models method presence with a sub-interface instead of reflection: a backend that
 * can type into a live session implements this in addition to {@link SandboxSession}, and callers
 * test for it exactly like the skills capability tests for {@code SandboxEntryMaterializer}.</p>
 */
public interface SandboxPtySession extends SandboxSession {

    /**
     * Writes characters to an existing unified exec session and returns its recent output.
     *
     * @param args session id, characters to write, yield window and output budget
     * @return the session's recent output
     */
    String writeStdin(WriteStdinArgs args);
}
