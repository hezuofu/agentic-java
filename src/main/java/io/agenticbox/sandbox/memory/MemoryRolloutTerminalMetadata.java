package io.agenticbox.sandbox.memory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * How a rollout ended. Mirrors {@code SandboxMemoryTerminalMetadata} in {@code memory/rollouts.ts}.
 */
public record MemoryRolloutTerminalMetadata(
    TerminalState terminalState,
    String exceptionType,
    String exceptionMessage,
    boolean hasFinalOutput
) {

    /** The wire values the TS runtime writes, in the same spelling. */
    public enum TerminalState {
        COMPLETED("completed"),
        INTERRUPTED("interrupted"),
        CANCELLED("cancelled"),
        FAILED("failed"),
        MAX_TURNS_EXCEEDED("max_turns_exceeded"),
        GUARDRAIL_TRIPPED("guardrail_tripped");

        private final String wireValue;

        TerminalState(String wireValue) {
            this.wireValue = wireValue;
        }

        public String wireValue() {
            return wireValue;
        }
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("terminal_state", terminalState.wireValue());
        json.put("exception_type", exceptionType);
        json.put("exception_message", exceptionMessage);
        json.put("has_final_output", hasFinalOutput);
        return json;
    }
}
