package io.agenticbox.tools.hosted;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Resolves a {@link Computer} for a run context, mirroring the TypeScript
 * {@code ComputerConfig} initializer form. Use {@link #of(Computer)} to wrap a
 * plain shared instance, or {@link #of(Function, BiConsumer)} to supply a
 * per-run create/dispose lifecycle.
 *
 * <p>The overridable {@link #dispose(Computer, RunContext)} hook mirrors the
 * {@code dispose} member of the TypeScript {@code ComputerProvider}; the
 * runner calls it once when the run that resolved the computer ends.</p>
 */
@FunctionalInterface
public interface ComputerProvider {
    Computer provide(RunContext runContext);

    /** Releases a computer created for {@code runContext}; the default does nothing. */
    default void dispose(Computer computer, RunContext runContext) {
    }

    static ComputerProvider of(Computer computer) {
        Objects.requireNonNull(computer, "computer");
        return runContext -> computer;
    }

    /**
     * Builds a provider with a per-run disposer, matching the TypeScript
     * {@code { create, dispose }} provider form. The dispose action receives the
     * run context and the resolved computer; a {@code null} disposer is a no-op.
     */
    static ComputerProvider of(Function<RunContext, Computer> create,
                               BiConsumer<RunContext, Computer> dispose) {
        Objects.requireNonNull(create, "create");
        return new ComputerProvider() {
            @Override
            public Computer provide(RunContext runContext) {
                return create.apply(runContext);
            }

            @Override
            public void dispose(Computer computer, RunContext runContext) {
                if (dispose != null) {
                    dispose.accept(runContext, computer);
                }
            }
        };
    }
}
