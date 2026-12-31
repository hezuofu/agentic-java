package io.agenticbox.runner;

import io.agenticbox.Agent;
import java.util.function.Supplier;

/**
 * Resolves the message shown when an output guardrail withholds terminal tool output. Mirrors
 * {@code runner/outputGuardrailBlockedMessage.ts}: a configured string or formatter can replace the
 * default placeholder, but never with an empty value, and formatter failures fail closed.
 */
public final class OutputGuardrailBlockedMessages {

    /** The default data-free placeholder. Mirrors {@code OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT}. */
    public static final String OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT =
            "Output withheld by an output guardrail.";

    private OutputGuardrailBlockedMessages() {}

    /** Arguments handed to a formatter. Mirrors {@code OutputGuardrailBlockedMessageArgs}. */
    public record OutputGuardrailBlockedMessageArgs(
            String defaultMessage,
            String guardrailName,
            Agent agent,
            Agent.Context runContext) {

        public OutputGuardrailBlockedMessageArgs {
            defaultMessage = defaultMessage == null ? OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT : defaultMessage;
        }
    }

    /**
     * A configured blocked-message formatter. Mirrors
     * {@code OutputGuardrailBlockedMessageFormatter}: returning null or an empty string falls back to
     * the default message.
     */
    @FunctionalInterface
    public interface OutputGuardrailBlockedMessageFormatter {
        String format(OutputGuardrailBlockedMessageArgs args) throws Exception;
    }

    /**
     * Resolves the message for a guardrail name, or returns null when nothing is configured.
     * Mirrors {@code createOutputGuardrailBlockedMessageResolver}; the resolver is a supplier of the
     * final message so callers can run it lazily.
     *
     * @param configured a message string or formatter; null means "keep the SDK default flow"
     * @param agent the agent whose terminal tool output was rejected
     * @param runContext the active run context
     */
    public static java.util.function.Function<String, Supplier<String>> createResolver(
            Object configured, Agent agent, Agent.Context runContext) {
        if (configured == null) {
            return null;
        }
        OutputGuardrailBlockedMessageFormatter formatter;
        if (configured instanceof String text) {
            formatter = args -> text;
        } else if (configured instanceof OutputGuardrailBlockedMessageFormatter candidate) {
            formatter = candidate;
        } else {
            throw new IllegalArgumentException(
                    "Output guardrail blocked message must be a string or a formatter");
        }
        return guardrailName -> () -> resolve(formatter,
                new OutputGuardrailBlockedMessageArgs(
                        OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT, guardrailName, agent, runContext));
    }

    /** Resolves one message, falling back to the default on empty output or formatter failure. */
    public static String resolve(
            OutputGuardrailBlockedMessageFormatter formatter, OutputGuardrailBlockedMessageArgs args) {
        if (formatter == null) {
            return args.defaultMessage();
        }
        try {
            String resolved = formatter.format(args);
            if (resolved != null && !resolved.isEmpty()) {
                return resolved;
            }
        } catch (Exception ignored) {
            // Formatter failures fail closed without exposing error details.
        }
        return args.defaultMessage();
    }

    /** Resolves a configured message value, which may be a plain string. */
    public static String resolveConfigured(Object configured, OutputGuardrailBlockedMessageArgs args) {
        if (configured instanceof String text) {
            return text.isEmpty() ? args.defaultMessage() : text;
        }
        if (configured instanceof OutputGuardrailBlockedMessageFormatter formatter) {
            return resolve(formatter, args);
        }
        return args.defaultMessage();
    }
}
