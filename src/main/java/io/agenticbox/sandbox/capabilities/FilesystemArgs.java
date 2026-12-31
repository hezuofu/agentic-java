package io.agenticbox.sandbox.capabilities;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Arguments for the filesystem capability, mirroring {@code FilesystemArgs} in
 * {@code src/sandbox/capabilities/filesystem.ts}.
 *
 * <p>TypeScript's {@code ConfigureCapabilityTools} may be async; the JVM port takes a plain
 * {@link UnaryOperator} because the tool list is built synchronously here.</p>
 */
public record FilesystemArgs(UnaryOperator<List<Object>> configureTools) {

    /** No custom tool configuration. */
    public static final FilesystemArgs DEFAULT = new FilesystemArgs(null);

    public FilesystemArgs {
        // Nothing to normalise: a null configureTools simply means "leave the tools alone".
    }

    public static FilesystemArgs of(UnaryOperator<List<Object>> configureTools) {
        return new FilesystemArgs(configureTools);
    }

    /** Applies {@code configureTools} when present, otherwise returns {@code tools} unchanged. */
    public List<Object> configure(List<Object> tools) {
        List<Object> copy = tools == null ? List.of() : List.copyOf(tools);
        return configureTools == null ? copy : configureTools.apply(copy);
    }
}
