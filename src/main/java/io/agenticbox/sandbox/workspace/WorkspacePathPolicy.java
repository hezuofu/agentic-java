package io.agenticbox.sandbox.workspace;

import static io.agenticbox.sandbox.path.PosixPath.hasBackslashPathSeparator;
import static io.agenticbox.sandbox.path.PosixPath.hasEscapingParentPathSegment;
import static io.agenticbox.sandbox.path.PosixPath.hasParentPathSegment;
import static io.agenticbox.sandbox.path.PosixPath.isUnderPosixPath;
import static io.agenticbox.sandbox.path.PosixPath.normalizePosixPath;
import static io.agenticbox.sandbox.path.PosixPath.relativePosixPathWithinRoot;

import io.agenticbox.sandbox.error.SandboxInvalidManifestPathError;
import io.agenticbox.sandbox.pathgrants.PathGrants;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Enforces the sandbox workspace root plus explicitly granted extra paths.
 * Mirrors {@code WorkspacePathPolicy} in workspacePaths.ts. Any path that is not
 * under the workspace root and is not covered by a read-allowed grant is
 * rejected with {@link SandboxInvalidManifestPathError}.
 */
public final class WorkspacePathPolicy {
    private final String root;
    private final List<SandboxPathGrant> extraPathGrants;

    public WorkspacePathPolicy(String root, List<SandboxPathGrant> extraPathGrants) {
        if (hasParentPathSegment(root)) {
            throw new IllegalArgumentException("Sandbox workspace root must not contain parent segments.");
        }
        if (hasBackslashPathSeparator(root)) {
            throw new IllegalArgumentException("Sandbox path \"" + root + "\" must use \"/\" separators.");
        }
        String normalizedRoot = normalizePosixPath(root);
        if (!normalizedRoot.startsWith("/")) {
            throw new IllegalArgumentException("Sandbox workspace root must be absolute.");
        }
        this.root = normalizedRoot;

        List<SandboxPathGrant> grants = new ArrayList<>();
        if (extraPathGrants != null) {
            grants.addAll(extraPathGrants);
        }
        grants.sort(Comparator.comparingInt((SandboxPathGrant g) -> g.path().length()).reversed());
        this.extraPathGrants = List.copyOf(grants);
    }

    /**
     * Builds a policy from unvalidated grant inputs, normalizing each grant.
     * Mirrors the TypeScript constructor which normalizes init grants.
     */
    public static WorkspacePathPolicy fromInit(String root, List<SandboxPathGrantInit> extraPathGrants) {
        List<SandboxPathGrant> grants = new ArrayList<>();
        if (extraPathGrants != null) {
            for (SandboxPathGrantInit init : extraPathGrants) {
                grants.add(PathGrants.normalize(init));
            }
        }
        return new WorkspacePathPolicy(root, grants);
    }

    /**
     * Builds a policy from the option record, mirroring {@code new WorkspacePathPolicy(options)}.
     */
    public static WorkspacePathPolicy of(WorkspacePathPolicyOptions options) {
        return fromInit(options.root(), options.extraPathGrants());
    }

    public String root() {
        return root;
    }

    public List<SandboxPathGrant> extraPathGrants() {
        return extraPathGrants;
    }

    /**
     * Resolves a workspace-relative or absolute POSIX path, applying the root
     * and extra grants. A {@code forWrite} request rejects read-only grants.
     */
    public ResolvedSandboxPath resolve(String path, boolean forWrite) {
        String originalPath = path == null ? "" : path;
        String trimmed = originalPath.trim();
        String normalizedPath;
        if (trimmed.isEmpty()) {
            normalizedPath = root;
        } else if (trimmed.startsWith("/")) {
            normalizedPath = normalizeSandboxPath(trimmed, originalPath);
        } else {
            normalizedPath = joinPosix(root, normalizeSandboxPath(trimmed, originalPath));
        }

        String workspaceRelativePath = relativePosixPathWithinRoot(root, normalizedPath);
        if (workspaceRelativePath != null) {
            return new ResolvedSandboxPath(normalizedPath, workspaceRelativePath, null);
        }

        SandboxPathGrant grant = matchingGrant(normalizedPath);
        if (grant != null) {
            if (forWrite && grant.readOnly()) {
                throw new SandboxInvalidManifestPathError(
                        "Sandbox path \"" + originalPath + "\" uses read-only extra path grant \"" + grant.path() + "\".");
            }
            return new ResolvedSandboxPath(normalizedPath, null, grant);
        }

        throw new SandboxInvalidManifestPathError(
                "Sandbox path \"" + originalPath + "\" escapes the workspace root.");
    }

    /** Resolves a path with the TypeScript-style option record; {@code forWrite} defaults to false. */
    public ResolvedSandboxPath resolve(String path, ResolveSandboxPathOptions options) {
        return resolve(path, options != null && options.forWrite());
    }

    private SandboxPathGrant matchingGrant(String path) {
        for (SandboxPathGrant grant : extraPathGrants) {
            if (isUnderPosixPath(path, grant.path())) {
                return grant;
            }
        }
        return null;
    }

    private static String joinPosix(String root, String relativePath) {
        String base = root.replaceAll("/+$", "");
        return normalizePosixPath(relativePath.isEmpty() ? base : base + "/" + relativePath);
    }

    private static String normalizeSandboxPath(String path, String originalPath) {
        if (hasBackslashPathSeparator(path)) {
            throw new IllegalArgumentException("Sandbox path \"" + originalPath + "\" must use \"/\" separators.");
        }
        if (hasEscapingParentPathSegment(path)) {
            throw new SandboxInvalidManifestPathError("Sandbox path \"" + originalPath + "\" must not escape root.");
        }
        return normalizePosixPath(path);
    }
}
