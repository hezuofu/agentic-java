package io.agenticbox.sandbox.session;

import java.util.List;

/**
 * A live sandbox session. Mirrors {@code SandboxSessionLike} in session.ts with
 * the subset this port implements. PTY-backed interaction is intentionally not
 * exposed on the JVM; backends that cannot support a feature must throw the
 * typed {@code SandboxUnsupportedFeatureError} rather than fake success.
 */
public interface SandboxSession {
    String backendId();

    default boolean supportsPty() {
        return false;
    }

    SandboxExecResult execCommand(ExecCommandArgs args);

    byte[] readFile(String path, long maxBytes);

    void writeFile(String path, byte[] content);

    List<SandboxDirectoryEntry> listDirectory(String path);

    boolean exists(String path);

    /** Captures a version-1 workspace archive. */
    byte[] createSnapshot();

    /** Restores a version-1 workspace archive, clearing the workspace first. */
    void restoreSnapshot(byte[] data);

    void close();
}
