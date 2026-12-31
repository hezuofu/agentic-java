package io.agenticbox.sandbox.session;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;

/**
 * Options for archive capture/restore, mirroring {@code WorkspaceArchiveOptions} in
 * {@code sandbox/session.ts}.
 *
 * @param archiveLimits optional archive size/member caps; {@code null} means backend defaults
 */
public record WorkspaceArchiveOptions(SandboxArchiveLimits archiveLimits) {

    public static final WorkspaceArchiveOptions NONE = new WorkspaceArchiveOptions(null);

    public static WorkspaceArchiveOptions of(SandboxArchiveLimits limits) {
        return new WorkspaceArchiveOptions(limits);
    }
}
