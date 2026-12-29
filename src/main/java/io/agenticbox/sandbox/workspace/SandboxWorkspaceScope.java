package io.agenticbox.sandbox.workspace;

import static io.agenticbox.sandbox.path.PosixPath.hasBackslashPathSeparator;
import static io.agenticbox.sandbox.path.PosixPath.hasParentPathSegment;
import static io.agenticbox.sandbox.path.PosixPath.normalizePosixPath;

import io.agenticbox.error.UserError;

/**
 * Workspace-relative working directory scope. Mirrors {@code SandboxWorkspaceScope}.
 */
public final class SandboxWorkspaceScope {
    private final String cwd;

    private SandboxWorkspaceScope(String cwd) {
        this.cwd = cwd;
    }

    public static SandboxWorkspaceScope fromCwd(String cwd) {
        return new SandboxWorkspaceScope(cwd == null ? null : normalizeSandboxCwd(cwd));
    }

    public static SandboxWorkspaceScope unanchored() {
        return new SandboxWorkspaceScope(null);
    }

    public String cwd() {
        return cwd;
    }

    /**
     * Anchors a possibly-relative path to the cwd. Absolute paths pass through.
     */
    public String anchor(String path) {
        if (cwd == null) {
            return path;
        }
        String trimmed = path == null ? "" : path.trim();
        if (trimmed.isEmpty()) {
            return cwd;
        }
        if (trimmed.startsWith("/")) {
            return trimmed;
        }
        return cwd + "/" + trimmed;
    }

    /** Joins a workspace-relative resource path to the workspace root via cwd. */
    public String modelResourcePath(String workspaceRoot, String path) {
        if (cwd == null) {
            return path;
        }
        String normalizedRoot = normalizeWorkspaceRoot(workspaceRoot);
        String normalizedPath = normalizeWorkspaceRelativeResourcePath(path);
        if (normalizedPath.isEmpty()) {
            return normalizedRoot;
        }
        return joinPosix(normalizedRoot, normalizedPath);
    }

    public String absoluteCwd(String workspaceRoot) {
        return cwd == null ? null : modelResourcePath(workspaceRoot, cwd);
    }

    /** Mirrors {@code normalizeSandboxCwd}. */
    public static String normalizeSandboxCwd(String cwd) {
        if (cwd == null) {
            throw new UserError("sandbox.cwd must be a string.");
        }
        String trimmed = cwd.trim();
        if (trimmed.isEmpty()) {
            throw new UserError("sandbox.cwd must be non-empty.");
        }
        if (hasBackslashPathSeparator(cwd)) {
            throw new UserError("sandbox.cwd must use POSIX path separators.");
        }
        if (trimmed.startsWith("/")) {
            throw new UserError("sandbox.cwd must be workspace-relative.");
        }
        if (hasParentPathSegment(cwd)) {
            throw new UserError("sandbox.cwd must not contain parent segments.");
        }
        String normalized = normalizePosixPath(trimmed);
        if (".".equals(normalized)) {
            throw new UserError("sandbox.cwd must be non-empty.");
        }
        return normalized;
    }

    private static String normalizeWorkspaceRoot(String root) {
        if (hasBackslashPathSeparator(root)) {
            throw new UserError("Sandbox workspace root must use POSIX path separators.");
        }
        if (hasParentPathSegment(root)) {
            throw new UserError("Sandbox workspace root must not contain parent segments.");
        }
        String normalized = normalizePosixPath(root);
        if (!normalized.startsWith("/")) {
            throw new UserError("Sandbox workspace root must be POSIX absolute.");
        }
        return normalized;
    }

    private static String normalizeWorkspaceRelativeResourcePath(String path) {
        String trimmed = path.trim();
        if (trimmed.isEmpty()) {
            throw new UserError("Sandbox resource path must be non-empty.");
        }
        if (hasBackslashPathSeparator(path)) {
            throw new UserError("Sandbox resource path must use POSIX path separators.");
        }
        if (trimmed.startsWith("/")) {
            throw new UserError("Sandbox resource path must be workspace-relative.");
        }
        if (hasParentPathSegment(path)) {
            throw new UserError("Sandbox resource path must not contain parent segments.");
        }
        String normalized = normalizePosixPath(trimmed);
        return ".".equals(normalized) ? "" : normalized;
    }

    private static String joinPosix(String root, String relativePath) {
        String base = root.replaceAll("/+$", "");
        return normalizePosixPath(relativePath.isEmpty() ? base : base + "/" + relativePath);
    }
}
