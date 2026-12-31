package io.agenticbox.sandbox;

import java.util.Objects;

/**
 * Base instructions for a sandbox agent. Mirrors {@code SandboxBaseInstructions} in
 * {@code sandbox/agent.ts}, the union {@code string | (runContext, agent) => string}.
 *
 * <p>Java has no union, so both forms share this interface: {@link Text} for the static string and
 * {@link Dynamic} for the function. The dynamic form is invoked with the {@code runContext} the
 * caller supplies and the agent itself.</p>
 */
public interface SandboxBaseInstructions {

    /** Renders the instructions. */
    String resolve(Object runContext, SandboxAgent agent);

    /** The static {@code string} form. */
    record Text(String value) implements SandboxBaseInstructions {
        public Text {
            Objects.requireNonNull(value, "base instructions text must not be null");
        }

        @Override
        public String resolve(Object runContext, SandboxAgent agent) {
            return value;
        }
    }

    /** The dynamic {@code (runContext, agent) => string} form. */
    @FunctionalInterface
    interface Dynamic extends SandboxBaseInstructions {
        String apply(Object runContext, SandboxAgent agent) throws Exception;

        @Override
        default String resolve(Object runContext, SandboxAgent agent) {
            try {
                return apply(runContext, agent);
            } catch (RuntimeException ex) {
                throw ex;
            } catch (Exception ex) {
                throw new IllegalStateException("base instructions function failed", ex);
            }
        }
    }

    /** Wraps the string form. */
    static SandboxBaseInstructions of(String instructions) {
        return new Text(instructions);
    }

    /** Wraps the dynamic form. */
    static SandboxBaseInstructions of(Dynamic instructions) {
        Objects.requireNonNull(instructions, "base instructions function must not be null");
        return instructions;
    }

    /** Whether this is the static text form. */
    default boolean isText() {
        return this instanceof Text;
    }
}
