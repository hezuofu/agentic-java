package io.agenticbox.log;

import io.agenticbox.config.Config;

/**
 * A logger with {@code debug}/{@code warn}/{@code error} methods plus the two suppression
 * flags, mirroring the {@code Logger} type in {@code src/logger.ts}.
 *
 * <p>The flags are read on every call rather than captured, because the TypeScript object
 * exposes {@code dontLogModelData}/{@code dontLogToolData} as getters over the live config.</p>
 */
public interface Log {

    /** The namespace used for the underlying logger. */
    String namespace();

    /** Logs at debug level; {@code npm debug} semantics, so it is normally silent. */
    void debug(String message, Object... args);

    /** Logs at error level. */
    void error(String message, Object... args);

    /** Logs at warning level. */
    void warn(String message, Object... args);

    /** Whether model data must be redacted from logs. */
    default boolean dontLogModelData() {
        return Config.dontLogModelData();
    }

    /** Whether tool data must be redacted from logs. */
    default boolean dontLogToolData() {
        return Config.dontLogToolData();
    }
}
