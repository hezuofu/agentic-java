package io.agenticbox.sandbox.session;

import io.agenticbox.sandbox.entries.Entry;

/**
 * Optional session SPI for staging one manifest entry into a live workspace. Mirrors the
 * {@code materializeEntry} hook in {@code SandboxSessionLike}: the skills capability uses it to
 * stage a single lazily indexed skill on demand.
 *
 * <p>Backends that cannot materialize entries must not implement this interface; callers detect the
 * absence and fail with a typed error instead of silently skipping the copy.
 */
public interface SandboxEntryMaterializer {

    /** Copies {@code entry} to {@code path}, creating parent directories as needed. */
    void materializeEntry(String path, Entry entry);
}
