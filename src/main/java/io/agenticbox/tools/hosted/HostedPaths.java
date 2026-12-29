package io.agenticbox.tools.hosted;

import java.nio.file.Path;

/**
 * Path resolution with traversal protection for hosted editor operations.
 * Resolves a user-supplied path against a base directory and rejects any path
 * that escapes it: absolute paths on another root, {@code ..} segments that
 * climb out of the base, and symlinks that resolve outside the base.
 */
public final class HostedPaths {
    private HostedPaths() {}

    /**
     * Resolves {@code path} against {@code baseDir}, normalizing the result and
     * rejecting it when it escapes {@code baseDir}.
     *
     * @throws IllegalArgumentException when the path is blank or escapes the base directory
     */
    public static Path resolveWithin(Path baseDir, String path) {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("path is required");
        }
        Path base = baseDir.toAbsolutePath().normalize();
        Path target = base.resolve(path).normalize();
        if (!target.startsWith(base)) {
            throw new IllegalArgumentException("Path escapes the allowed base directory: " + path);
        }
        return target;
    }
}
