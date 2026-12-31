package io.agenticbox.sandbox.session;

/**
 * Arguments for {@code readFile}, mirroring the {@code ReadFileArgs} type in
 * {@code sandbox/session.ts}.
 *
 * @param path file path inside the sandbox
 * @param runAs optional user identity the read should run as
 * @param maxBytes optional cap on how many bytes to read; {@code null} means the backend default
 */
public record ReadFileArgs(String path, String runAs, Long maxBytes) {
    public ReadFileArgs {
        if (path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        if (maxBytes != null && maxBytes < 0) {
            throw new IllegalArgumentException("maxBytes must not be negative");
        }
    }

    public ReadFileArgs(String path) {
        this(path, null, null);
    }
}
