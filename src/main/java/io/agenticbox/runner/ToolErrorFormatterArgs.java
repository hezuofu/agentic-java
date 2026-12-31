package io.agenticbox.runner;

import io.agenticbox.tools.hosted.RunContext;
import java.util.Objects;

/**
 * Arguments handed to a {@link ToolErrorFormatter}. Mirrors {@code ToolErrorFormatterArgs} in
 * {@code run.ts}.
 *
 * @param kind the category of the error
 * @param toolType which tool runtime produced the error
 * @param toolName the tool name reported to the model
 * @param callId the unique tool-call identifier
 * @param defaultMessage the SDK's own message for this error kind
 * @param runContext the active run context; null when the caller has none at hand
 */
public record ToolErrorFormatterArgs(
        ToolErrorKind kind,
        ToolType toolType,
        String toolName,
        String callId,
        String defaultMessage,
        RunContext runContext) {

    public ToolErrorFormatterArgs {
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(toolType, "toolType must not be null");
        toolName = toolName == null ? "" : toolName;
        callId = callId == null ? "" : callId;
        defaultMessage = defaultMessage == null ? "" : defaultMessage;
    }

    /** The tool runtimes a tool error can come from. */
    public enum ToolType {
        FUNCTION("function"),
        COMPUTER("computer"),
        SHELL("shell"),
        APPLY_PATCH("apply_patch");

        private final String wireValue;

        ToolType(String wireValue) {
            this.wireValue = wireValue;
        }

        public String wireValue() {
            return wireValue;
        }

        public static ToolType fromWire(String value) {
            for (ToolType type : values()) {
                if (type.wireValue.equals(value)) {
                    return type;
                }
            }
            throw new IllegalArgumentException("Unknown tool type: " + value);
        }
    }
}
