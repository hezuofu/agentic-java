package io.agenticbox.sandbox.session;

import io.agenticbox.sandbox.entries.Entry;

/**
 * Arguments for {@code materializeEntry}, mirroring the {@code MaterializeEntryArgs} type in
 * {@code sandbox/session.ts}.
 *
 * @param path destination path inside the sandbox
 * @param entry manifest entry to stage
 * @param runAs optional user identity the copy should run as
 */
public record MaterializeEntryArgs(String path, Entry entry, String runAs) {
    public MaterializeEntryArgs {
        if (path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        if (entry == null) {
            throw new IllegalArgumentException("entry must not be null");
        }
    }

    public MaterializeEntryArgs(String path, Entry entry) {
        this(path, entry, null);
    }
}
