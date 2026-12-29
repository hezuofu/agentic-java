package io.agenticbox.memory;

/**
 * Compaction request arguments, mirroring {@code OpenAIResponsesCompactionArgs}
 * in {@code packages/agentic/src/memory/session.ts}.
 */
public record OpenAIResponsesCompactionArgs(String responseId, CompactionMode compactionMode,
                                            Boolean store, Boolean force) {

    /** Mirrors {@code 'previous_response_id' | 'input' | 'auto'}. */
    public enum CompactionMode {
        PREVIOUS_RESPONSE_ID,
        INPUT,
        AUTO;

        /** Converts a snake_case wire value; returns {@code null} when absent. */
        public static CompactionMode fromWire(String value) {
            if (value == null) {
                return null;
            }
            return switch (value) {
                case "previous_response_id" -> PREVIOUS_RESPONSE_ID;
                case "input" -> INPUT;
                case "auto" -> AUTO;
                default -> throw new IllegalArgumentException("Unknown compaction mode: " + value);
            };
        }

        public String toWire() {
            return switch (this) {
                case PREVIOUS_RESPONSE_ID -> "previous_response_id";
                case INPUT -> "input";
                case AUTO -> "auto";
            };
        }
    }

    public static OpenAIResponsesCompactionArgs of(String responseId) {
        return new OpenAIResponsesCompactionArgs(responseId, null, null, null);
    }
}
