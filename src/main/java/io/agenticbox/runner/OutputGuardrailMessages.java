package io.agenticbox.runner;

import io.agenticbox.Agent;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Resolves the message shown in place of an output a guardrail rejected, mirroring
 * {@code runner/outputGuardrailBlockedMessage.ts}.
 *
 * <p>The default placeholder carries no data. A caller may configure a fixed string or a formatter
 * that receives the rejecting guardrail's name, but every failure path — an empty value, a throw, an
 * unreadable result — falls back to the placeholder, so a broken formatter can never leak the
 * rejected output.</p>
 */
public final class OutputGuardrailMessages {
    /** The data-free placeholder, identical to {@code OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT}. */
    public static final String BLOCKED_TOOL_OUTPUT = "Output withheld by an output guardrail.";

    private OutputGuardrailMessages() {
    }

    /** What a formatter is told about the rejection. */
    public record Args(String defaultMessage, String guardrailName, Agent agent,
                       Agent.Context runContext) {
        public Args {
            Objects.requireNonNull(defaultMessage, "defaultMessage");
            Objects.requireNonNull(guardrailName, "guardrailName");
        }
    }

    /** A caller-owned message formatter. */
    @FunctionalInterface
    public interface Formatter {
        /** Returns the message to show, or {@code null} to fall back to the default. */
        String format(Args args);
    }

    /** Mirrors {@code resolveOutputGuardrailBlockedMessage} for a fixed message. */
    public static String resolve(String configured, Args args) {
        return configured != null && !configured.isEmpty() ? configured : args.defaultMessage();
    }

    /** Mirrors {@code resolveOutputGuardrailBlockedMessage} for a formatter. */
    public static String resolve(Formatter configured, Args args) {
        if (configured == null) return args.defaultMessage();
        try {
            var resolved = configured.format(args);
            if (resolved != null && !resolved.isEmpty()) return resolved;
        } catch (RuntimeException failure) {
            // Formatter failures fail closed without exposing error details.
            return args.defaultMessage();
        }
        return args.defaultMessage();
    }

    /**
     * Mirrors {@code createOutputGuardrailBlockedMessageResolver}: an unconfigured guardrail returns
     * {@code null}, so the caller keeps its own default rather than paying for a formatter that can
     * only echo the placeholder.
     */
    public static Function<String, String> resolver(String configured, Supplier<Args> args) {
        if (configured == null) return null;
        return guardrailName -> resolve(configured, argsWith(args.get(), guardrailName));
    }

    /** The formatter variant of {@link #resolver(String, Supplier)}. */
    public static Function<String, String> resolver(Formatter configured, Supplier<Args> args) {
        if (configured == null) return null;
        return guardrailName -> resolve(configured, argsWith(args.get(), guardrailName));
    }

    private static Args argsWith(Args args, String guardrailName) {
        return new Args(args.defaultMessage(), guardrailName, args.agent(), args.runContext());
    }
}
