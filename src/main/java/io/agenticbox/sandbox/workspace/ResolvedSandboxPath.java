package io.agenticbox.sandbox.workspace;

import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;

/**
 * Result of resolving a sandbox path through {@link WorkspacePathPolicy}.
 * Mirrors {@code ResolvedSandboxPath}.
 *
 * @param path normalized POSIX sandbox path
 * @param workspaceRelativePath relative path under the workspace root, or null when the path is outside the root (grant)
 * @param grant the extra path grant that authorized the path, or null when inside the workspace root
 */
public record ResolvedSandboxPath(String path, String workspaceRelativePath, SandboxPathGrant grant) {

    public boolean isWithinWorkspaceRoot() {
        return workspaceRelativePath != null;
    }
}
