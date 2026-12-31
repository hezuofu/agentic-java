package io.agenticbox.sandbox.entries;

/**
 * A git repository cloned into the sandbox. Mirrors {@code GitRepo}.
 *
 * <p>The compact constructor mirrors the git_repo branch of {@code normalizeEntries} in
 * {@code sandbox/manifest.ts}: the repo must be non-empty (trimmed), and a URL-like repo
 * must not start with {@code "-"} so option-shaped values (e.g. {@code --upload-pack=...})
 * can never travel into the host git invocation through a manifest. Because records are
 * immutable this check covers every construction path, which subsumes the reference's
 * re-validation of mutable manifest snapshots on {@code applyManifest}.</p>
 */
public record GitRepoEntry(EntryCommon common, String host, String repo, String ref, String subpath)
        implements Entry {

    public GitRepoEntry {
        if (repo == null || repo.isBlank()) {
            throw new IllegalArgumentException("git_repo entries must include a non-empty repo.");
        }
        repo = repo.trim();
        if (repo.startsWith("-") && repo.contains("://")) {
            throw new IllegalArgumentException("git_repo repository URL must not start with \"-\".");
        }
    }

    @Override
    public String type() {
        return "git_repo";
    }
}
