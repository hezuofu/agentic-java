package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;

/**
 * Arguments of a call-model input filter. Mirrors {@code CallModelInputFilterArgs} in
 * {@code runner/conversation.ts}.
 *
 * @param modelData the prepared model input payload ({@code ModelInputData}: input items plus
 *     optional instructions)
 * @param agent the agent whose model call is being prepared
 * @param context the run context value, or null
 */
public record CallModelInputFilterArgs(JsonNode modelData, Agent agent, Object context) {

    public CallModelInputFilterArgs {
        if (modelData == null) {
            throw new IllegalArgumentException("Call model input filter requires modelData");
        }
        if (agent == null) {
            throw new IllegalArgumentException("Call model input filter requires an agent");
        }
    }
}
