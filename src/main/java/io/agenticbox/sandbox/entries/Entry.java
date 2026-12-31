package io.agenticbox.sandbox.entries;

import io.agenticbox.sandbox.permissions.Permissions;

/**
 * A manifest entry. Mirrors the {@code Entry} union in
 * {@code packages/agentic/src/sandbox/entries/types.ts}.
 */
public sealed interface Entry permits DirEntry, FileEntry, LocalFileEntry, LocalDirEntry,
        GitRepoEntry, MountEntry, TypedMount {

    /** Common entry fields (description/ephemeral/group/permissions). */
    EntryCommon common();

    /** The entry type discriminator, e.g. {@code dir}, {@code file}, {@code s3_mount}. */
    String type();

    default String description() {
        return common().description();
    }

    default boolean ephemeral() {
        return common().ephemeral();
    }

    default String group() {
        return common().group();
    }

    default Permissions permissions() {
        return common().permissions();
    }

    /** Returns true when the entry is a generic or typed mount. */
    default boolean isMount() {
        return this instanceof MountEntry || this instanceof TypedMount;
    }

    /** Returns true for a plain directory entry. Mirrors {@code isDir(entry)}. */
    default boolean isDir() {
        return this instanceof DirEntry;
    }

    /** Returns true for a git repository entry. Mirrors {@code isGitRepo(entry)}. */
    default boolean isGitRepo() {
        return this instanceof GitRepoEntry;
    }

    /**
     * Returns true for entries that behave like directories when materialised.
     * Mirrors {@code isDirectoryLikeEntry(entry)}: dir, git repo, and mounts.
     */
    default boolean isDirectoryLikeEntry() {
        return isDir() || isGitRepo() || isMount();
    }
}
