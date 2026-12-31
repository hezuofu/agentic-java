package io.agenticbox.sandbox.session;

/**
 * Arguments for {@code listDirectory}, mirroring the {@code ListDirectoryArgs} type in
 * {@code sandbox/session.ts}.
 *
 * @param path directory path inside the sandbox
 * @param runAs optional user identity the listing should run as
 */
public record ListDirectoryArgs(String path, String runAs) {
    public ListDirectoryArgs {
        if (path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
    }

    public ListDirectoryArgs(String path) {
        this(path, null);
    }
}
