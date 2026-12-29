package io.agenticbox.error;

import io.agenticbox.tool.ToolGuardrails;

/** Raised when a tool input guardrail returns {@code throwException}. */
public final class ToolInputGuardrailTripwireTriggered extends AgentsException {
    private final ToolGuardrails.InputResult result;

    public ToolInputGuardrailTripwireTriggered(String message, ToolGuardrails.InputResult result) {
        super(message);
        this.result = result;
    }

    public ToolGuardrails.InputResult result() { return result; }
    public ToolGuardrails.InputResult getResult() { return result; }
}
