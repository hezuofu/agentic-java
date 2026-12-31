package io.agenticbox.sandbox.shared;

import java.nio.file.Path;

/**
 * Host path containment checks. Mirrors {@code sandbox/shared/hostPath.ts}.
 *
 * <p>All comparisons are made on normalised absolute paths. The TypeScript version normalises
 * POSIX-style strings; this port works on {@link Path} because the JVM has a real filesystem path
 * type, and callers that start from a string resolve it first.</p>
 */
public final class HostPaths {

    private HostPaths() {
    }

    /** True when {@code candidate} equals {@code root} or sits beneath it. */
    public static boolean isHostPathWithinRoot(String root, String candidate) {
        return isHostPathWithinRoot(Path.of(root), Path.of(candidate));
    }

    /** True when {@code candidate} equals {@code root} or sits beneath it. */
    public static boolean isHostPathWithinRoot(Path root, Path candidate) {
        Path normalizedRoot = normalize(root);
        Path normalizedCandidate = normalize(candidate);
        return normalizedCandidate.equals(normalizedRoot)
                || normalizedCandidate.startsWith(normalizedRoot);
    }

    /** True when {@code candidate} sits strictly beneath {@code root}. */
    public static boolean isHostPathStrictlyWithinRoot(String root, String candidate) {
        return isHostPathStrictlyWithinRoot(Path.of(root), Path.of(candidate));
    }

    /** True when {@code candidate} sits strictly beneath {@code root}. */
    public static boolean isHostPathStrictlyWithinRoot(Path root, Path candidate) {
        return !normalize(root).equals(normalize(candidate))
                && isHostPathWithinRoot(root, candidate);
    }

    /**
     * True when a workspace-relative path climbs out of the root, either as {@code ..} or as an
     * absolute path. Mirrors {@code relativeHostPathEscapesRoot}: the empty string means "the root
     * itself" and does not escape.
     */
    public static boolean relativeHostPathEscapesRoot(String relativePath) {
        if (relativePath == null || relativePath.isEmpty() || relativePath.equals(".")) {
            return false;
        }
        if (relativePath.startsWith("/") || relativePath.startsWith("\\")) {
            return true;
        }
        for (String segment : relativePath.split("[/\\\\]")) {
            if (segment.equals("..")) {
                return true;
            }
        }
        return false;
    }

    private static Path normalize(Path path) {
        return path.toAbsolutePath().normalize();
    }
}
