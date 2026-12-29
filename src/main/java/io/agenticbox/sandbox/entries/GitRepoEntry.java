package io.agenticbox.sandbox.entries;

/** A git repository cloned into the sandbox. Mirrors {@code GitRepo}. */
public record GitRepoEntry(EntryCommon common, String host, String repo, String ref, String subpath)
        implements Entry {

    @Override
    public String type() {
        return "git_repo";
    }
}
