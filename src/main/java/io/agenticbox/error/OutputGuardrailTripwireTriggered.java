package io.agenticbox.error;

import io.agenticbox.guardrail.Guardrails;

/** Raised when an agent output guardrail trips. */
public final class OutputGuardrailTripwireTriggered extends AgentsException {
    private final Guardrails.OutputResult result;

    public OutputGuardrailTripwireTriggered(String message, Guardrails.OutputResult result) {
        super(message);
        this.result = result;
    }

    public Guardrails.OutputResult result() { return result; }
    public Guardrails.OutputResult getResult() { return result; }
}
