package io.agenticbox.sandbox.capabilities;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Arguments for the shell capability, mirroring {@code ShellArgs} in
 * {@code src/sandbox/capabilities/shell.ts}.
 *
 * <p>TypeScript's {@code ConfigureCapabilityTools} may be async; the JVM port takes a plain
 * {@link UnaryOperator} because the tool list is built synchronously here.</p>
 */
public record ShellArgs(UnaryOperator<List<Object>> configureTools) {

    /** No custom tool configuration. */
    public static final ShellArgs DEFAULT = new ShellArgs(null);

    public static ShellArgs of(UnaryOperator<List<Object>> configureTools) {
        return new ShellArgs(configureTools);
    }

    /** Applies {@code configureTools} when present, otherwise returns {@code tools} unchanged. */
    public List<Object> configure(List<Object> tools) {
        List<Object> copy = tools == null ? List.of() : List.copyOf(tools);
        return configureTools == null ? copy : configureTools.apply(copy);
    }
}
