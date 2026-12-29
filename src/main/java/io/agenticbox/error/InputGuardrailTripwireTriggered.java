package io.agenticbox.error;

import io.agenticbox.guardrail.Guardrails;

/** Raised when an agent input guardrail trips. */
public final class InputGuardrailTripwireTriggered extends AgentsException {
    private final Guardrails.InputResult result;

    public InputGuardrailTripwireTriggered(String message, Guardrails.InputResult result) {
        super(message);
        this.result = result;
    }

    public Guardrails.InputResult result() { return result; }
    public Guardrails.InputResult getResult() { return result; }
}
