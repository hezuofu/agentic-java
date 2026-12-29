package io.agenticbox.error;

import io.agenticbox.tool.ToolGuardrails;

/** Raised when a tool output guardrail returns {@code throwException}. */
public final class ToolOutputGuardrailTripwireTriggered extends AgentsException {
    private final ToolGuardrails.OutputResult result;

    public ToolOutputGuardrailTripwireTriggered(String message, ToolGuardrails.OutputResult result) {
        super(message);
        this.result = result;
    }

    public ToolGuardrails.OutputResult result() { return result; }
    public ToolGuardrails.OutputResult getResult() { return result; }
}
