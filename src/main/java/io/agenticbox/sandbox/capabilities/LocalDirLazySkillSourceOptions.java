package io.agenticbox.sandbox.capabilities;

/**
 * Options for a local-directory lazy skill source, mirroring
 * {@code LocalDirLazySkillSourceOptions} in {@code sandbox/localSkills.ts}.
 *
 * @param src the local directory holding one child directory per skill
 * @param baseDir base directory used to resolve a relative {@code src}; defaults to the working
 *     directory
 */
public record LocalDirLazySkillSourceOptions(String src, String baseDir) {

    public LocalDirLazySkillSourceOptions {
        if (src == null || src.isBlank()) {
            throw new IllegalArgumentException("src must be a non-empty path.");
        }
    }

    public LocalDirLazySkillSourceOptions(String src) {
        this(src, null);
    }
}
