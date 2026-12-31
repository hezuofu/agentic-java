package io.agenticbox.sandbox.shared;

import java.util.Arrays;
import java.util.List;

/**
 * The remote-mount shell command allowlist, mirroring
 * {@code src/sandbox/shared/remoteMountCommandAllowlist.ts}.
 *
 * <p>The default list is what a remote mount may run when the manifest does not opt in to
 * anything else. A manifest that replaces it is treated as "custom", which is also the signal a
 * manifest merge uses to decide whether the update wins.</p>
 */
public final class RemoteMountCommandAllowlist {
    private RemoteMountCommandAllowlist() {}

    /** The commands allowed against a remote mount by default, in the reference order. */
    public static final List<String> DEFAULT = List.of(
            "ls", "find", "stat", "cat", "less", "head", "tail", "du", "grep", "rg", "wc",
            "sort", "cut", "cp", "tee", "echo", "mkdir", "rm");

    /** Whether {@code allowlist} is exactly the default, order included. */
    public static boolean isDefault(List<String> allowlist) {
        if (allowlist == null || allowlist.size() != DEFAULT.size()) {
            return false;
        }
        for (int index = 0; index < DEFAULT.size(); index++) {
            if (!DEFAULT.get(index).equals(allowlist.get(index))) {
                return false;
            }
        }
        return true;
    }

    /** Whether {@code allowlist} is a non-empty override of the default. */
    public static boolean hasCustom(List<String> allowlist) {
        return allowlist != null && !allowlist.isEmpty() && !isDefault(allowlist);
    }

    /** Convenience for callers holding an array. */
    public static boolean isDefault(String[] allowlist) {
        return allowlist != null && isDefault(Arrays.asList(allowlist));
    }
}
