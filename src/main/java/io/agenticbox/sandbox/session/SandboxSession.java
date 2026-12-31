package io.agenticbox.sandbox.session;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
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

    /**
     * Object-form {@code readFile}, mirroring the reference's {@code ReadFileArgs}. A null
     * {@code maxBytes} reads without a cap ({@code Long.MAX_VALUE}); {@code runAs} is carried for
     * backends with per-call identity support, and the default ignores it because the JVM binds
     * the identity at session level ({@code bindRunAs}).
     */
    default byte[] readFile(ReadFileArgs args) {
        ReadFileArgs value = java.util.Objects.requireNonNull(args, "args");
        return readFile(value.path(), value.maxBytes() == null ? Long.MAX_VALUE : value.maxBytes());
    }

    void writeFile(String path, byte[] content);

    List<SandboxDirectoryEntry> listDirectory(String path);

    /**
     * Object-form {@code listDirectory}, mirroring the reference's {@code ListDirectoryArgs}.
     * {@code runAs} is ignored for the same reason as in {@link #readFile(ReadFileArgs)}.
     */
    default List<SandboxDirectoryEntry> listDirectory(ListDirectoryArgs args) {
        return listDirectory(java.util.Objects.requireNonNull(args, "args").path());
    }

    boolean exists(String path);

    /** Captures a version-1 workspace archive. */
    byte[] createSnapshot();

    /**
     * Object-form snapshot capture, mirroring the reference's {@code WorkspaceArchiveOptions}.
     * Archive limits are enforced by backends that accept them; this default defers to the plain
     * {@link #createSnapshot()}.
     */
    default byte[] createSnapshot(WorkspaceArchiveOptions options) {
        return createSnapshot();
    }

    /** Restores a version-1 workspace archive, clearing the workspace first. */
    void restoreSnapshot(byte[] data);

    /**
     * Object-form snapshot restore, mirroring the reference's {@code WorkspaceArchiveOptions}.
     * This default defers to {@link #restoreSnapshot(byte[])}.
     */
    default void restoreSnapshot(byte[] data, WorkspaceArchiveOptions options) {
        restoreSnapshot(data);
    }

    /**
     * Returns an editor that writes through this session, mirroring the optional
     * {@code createEditor(runAs)} hook in session.ts.
     *
     * @param runAs optional user identity the writes should be attributed to
     * @return the editor, or {@code null} when this backend cannot edit files
     */
    default io.agenticbox.tools.hosted.Editor createEditor(String runAs) {
        return null;
    }

    /**
     * Renders an image from inside the session, mirroring the optional
     * {@code viewImage(args)} hook in session.ts.
     *
     * @return the image payload, or {@code null} when this backend cannot render images
     */
    default io.agenticbox.types.protocol.ToolOutputImage viewImage(ViewImageArgs args) {
        return null;
    }

    /**
     * Applies archive limits to archive reads from now on, mirroring the optional
     * {@code setArchiveLimits} hook in {@code session.ts}. The runtime calls it once a session is
     * acquired, so a backend that enforces limits while restoring an archive keeps them for the
     * lifetime of the session. Backends without archive enforcement inherit a no-op.
     */
    default void setArchiveLimits(SandboxArchiveLimits limits) {
    }

    void close();
}
