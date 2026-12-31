package io.agenticbox.sandbox.path;

import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import java.nio.file.Path;

/**
 * Host path containment helpers. Mirrors
 * {@code packages/agentic/src/sandbox/shared/hostPath.ts}.
 */
public final class HostPath {
    private HostPath() {}

    /**
     * Returns the effective host path for a grant, validating that a configured
     * hostPath is absolute (and drive-qualified on Windows). Mirrors
     * {@code sandboxPathGrantHostPath}.
     */
    public static String sandboxPathGrantHostPath(SandboxPathGrant grant) {
        String hostPath = grant.hasHostPath() ? grant.hostPath() : grant.path();
        if (grant.hasHostPath()) {
            Path path = Path.of(hostPath);
            if (!path.isAbsolute()) {
                throw new IllegalArgumentException(
                        "Sandbox path grant hostPath must be absolute on the current host: " + hostPath);
            }
        }
        return hostPath;
    }

    /**
     * A relative path escapes its root when it is {@code ..}, starts with
     * {@code ..<sep>} (the OS separator), or is itself absolute. Mirrors the
     * TypeScript {@code relativeHostPathEscapesRoot}.
     */
    public static boolean relativeHostPathEscapesRoot(String relativePath) {
        if (relativePath == null) {
            return true;
        }
        Path p = Path.of(relativePath);
        String sep = java.io.File.separator;
        return p.isAbsolute()
                || "..".equals(relativePath)
                || relativePath.startsWith(".." + sep);
    }

    /**
     * Mirrors {@code relativeHostPathEscapesRootOrSelf}: an empty relative path
     * (the root itself) is treated as escaping for strict containment.
     */
    public static boolean relativeHostPathEscapesRootOrSelf(String relativePath) {
        return relativePath == null || relativePath.isEmpty() || relativeHostPathEscapesRoot(relativePath);
    }

    /** True when {@code path} does not escape {@code root}. */
    public static boolean isHostPathWithinRoot(Path root, Path path) {
        return !relativeHostPathEscapesRoot(relativize(root, path));
    }

    /** True when {@code path} is strictly inside {@code root} (not the root itself). */
    public static boolean isHostPathStrictlyWithinRoot(Path root, Path path) {
        return !relativeHostPathEscapesRootOrSelf(relativize(root, path));
    }

    private static String relativize(Path root, Path path) {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path normalizedPath = path.toAbsolutePath().normalize();
        try {
            return normalizedRoot.relativize(normalizedPath).toString();
        } catch (IllegalArgumentException differentRoots) {
            // Different drives/roots on this host cannot be related; treat it as an escape.
            return "..";
        }
    }
}
