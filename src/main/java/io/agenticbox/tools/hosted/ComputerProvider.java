package io.agenticbox.tools.hosted;

/**
 * Resolves a {@link Computer} for a run context, mirroring the TypeScript
 * {@code ComputerConfig} initializer form. Use {@link #of(Computer)} to wrap a
 * plain shared instance.
 */
@FunctionalInterface
public interface ComputerProvider {
    Computer provide(RunContext runContext);

    static ComputerProvider of(Computer computer) {
        return runContext -> computer;
    }
}
