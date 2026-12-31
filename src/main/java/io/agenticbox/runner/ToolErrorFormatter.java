package io.agenticbox.runner;

/**
 * Formats the message a rejected or not-found tool call reports. Mirrors
 * {@code ToolErrorFormatter} in {@code run.ts}.
 *
 * <p>Returning {@code null} keeps the SDK's default message, matching TypeScript's
 * {@code string | undefined}.</p>
 */
@FunctionalInterface
public interface ToolErrorFormatter {

    String format(ToolErrorFormatterArgs args) throws Exception;
}
