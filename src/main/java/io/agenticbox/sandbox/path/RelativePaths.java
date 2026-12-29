package io.agenticbox.sandbox.path;

import java.util.Arrays;

/** Manifest-relative path helpers, mirroring {@code normalizeRelativePath} / {@code joinRelativePaths}. */
public final class RelativePaths {
    private RelativePaths() {
    }

    /** Drops empty and {@code .} segments; a lone {@code .} normalizes to the empty string. */
    public static String normalize(String path) {
        if (path == null) {
            return "";
        }
        return Arrays.stream(path.split("/"))
            .filter(part -> !part.isEmpty() && !part.equals("."))
            .reduce((left, right) -> left + "/" + right)
            .orElse("");
    }

    public static String join(String... parts) {
        StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            String normalized = normalize(part);
            if (normalized.isEmpty()) {
                continue;
            }
            if (joined.length() > 0) {
                joined.append('/');
            }
            joined.append(normalized);
        }
        return joined.toString();
    }

    /** True when one path equals the other or contains it as a directory prefix. */
    public static boolean pathsOverlap(String left, String right) {
        return left.equals(right)
            || left.startsWith(right + "/")
            || right.startsWith(left + "/");
    }
}
