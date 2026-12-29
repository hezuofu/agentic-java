package io.agenticbox.sandbox.path;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * POSIX path helpers. Mirrors
 * {@code packages/agentic/src/sandbox/shared/posixPath.ts}. These operate on
 * "/"-separated logical paths regardless of the host filesystem separator.
 */
public final class PosixPath {
    private PosixPath() {}

    public static boolean hasBackslashPathSeparator(String path) {
        return path != null && path.trim().contains("\\");
    }

    public static boolean hasParentPathSegment(String path) {
        if (path == null) {
            return false;
        }
        for (String segment : path.trim().split("/")) {
            if ("..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns true when a path contains a {@code ..} segment that escapes a
     * prefix that has already been consumed by earlier segments. Mirrors
     * {@code hasEscapingParentPathSegment}.
     */
    public static boolean hasEscapingParentPathSegment(String path) {
        if (path == null) {
            return false;
        }
        int depth = 0;
        for (String segment : path.trim().split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if (!"..".equals(segment)) {
                depth += 1;
                continue;
            }
            if (depth == 0) {
                return true;
            }
            depth -= 1;
        }
        return false;
    }

    /**
     * Normalizes a POSIX path, resolving "." and ".." segments lexically.
     * Mirrors {@code normalizePosixPath}.
     */
    public static String normalizePosixPath(String path) {
        if (path == null) {
            return ".";
        }
        String trimmed = path.trim();
        boolean absolute = trimmed.startsWith("/");
        Deque<String> segments = new ArrayDeque<>();

        for (String segment : trimmed.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (!segments.isEmpty()) {
                    segments.removeLast();
                }
                continue;
            }
            segments.addLast(segment);
        }

        String joined = String.join("/", segments);
        if (absolute) {
            return joined.isEmpty() ? "/" : "/" + joined;
        }
        return joined.isEmpty() ? "." : joined;
    }

    public static String posixDirname(String path) {
        if (path == null || "/".equals(path)) {
            return "/";
        }
        int end = path.length();
        while (end > 0 && path.charAt(end - 1) == '/') {
            end -= 1;
        }
        String normalized = path.substring(0, end);
        if (normalized.isEmpty() || "/".equals(normalized)) {
            return ".";
        }
        int index = normalized.lastIndexOf('/');
        if (index < 0) {
            return ".";
        }
        return index == 0 ? "/" : normalized.substring(0, index);
    }

    public static boolean isUnderPosixPath(String path, String root) {
        if ("/".equals(root)) {
            return path != null && path.startsWith("/");
        }
        return path != null && (path.equals(root) || path.startsWith(root + "/"));
    }

    /**
     * Returns the path relative to {@code root} when {@code path} is under it,
     * otherwise {@code null}. Mirrors {@code relativePosixPathWithinRoot}.
     */
    public static String relativePosixPathWithinRoot(String root, String path) {
        if (!isUnderPosixPath(path, root)) {
            return null;
        }
        if (path.equals(root)) {
            return "";
        }
        if ("/".equals(root)) {
            return path.substring(1);
        }
        return path.substring(root.length() + 1);
    }

    /** Splits a POSIX path into its non-empty segments. */
    public static List<String> segments(String path) {
        List<String> result = new ArrayList<>();
        if (path == null) {
            return result;
        }
        for (String segment : path.split("/")) {
            if (!segment.isEmpty()) {
                result.add(segment);
            }
        }
        return result;
    }
}
