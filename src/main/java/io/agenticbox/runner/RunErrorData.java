package io.agenticbox.runner;

import io.agenticbox.Agent;
import java.util.List;

/**
 * Snapshot of run data handed to an error handler, mirroring {@code RunErrorData} in
 * {@code src/runner/errorHandlers.ts}.
 *
 * <p>TypeScript types the item lists precisely ({@code AgentInputItem[]}, {@code RunItem[]},
 * {@code ModelResponse[]}); this port keeps them as {@code List<Object>} on purpose. The runner loop
 * is ported and {@code Runner.buildRunErrorData} fills every field with the real items and responses,
 * but a single element type cannot express "input items, run items and model responses" at once, and
 * narrowing to {@code List<Model.Item>} would reject the raw {@code Model.Response} entries the
 * reference passes through unchanged. The lists are copied on construction, so callers still cannot
 * mutate run state through the snapshot.</p>
 */
public record RunErrorData(Object input, List<Object> newItems, List<Object> history,
                           List<Object> output, List<Object> rawResponses, Agent lastAgent,
                           Object state) {

    public RunErrorData {
        newItems = newItems == null ? List.of() : List.copyOf(newItems);
        history = history == null ? List.of() : List.copyOf(history);
        output = output == null ? List.of() : List.copyOf(output);
        rawResponses = rawResponses == null ? List.of() : List.copyOf(rawResponses);
    }

    /** Run data with only the input populated; the minimal shape a handler can rely on. */
    public static RunErrorData ofInput(Object input) {
        return new RunErrorData(input, List.of(), List.of(), List.of(), List.of(), null, null);
    }

    /** Returns a copy carrying {@code lastAgent}. */
    public RunErrorData withLastAgent(Agent agent) {
        return new RunErrorData(input, newItems, history, output, rawResponses, agent, state);
    }

    /** Returns a copy carrying {@code state}. */
    public RunErrorData withState(Object value) {
        return new RunErrorData(input, newItems, history, output, rawResponses, lastAgent, value);
    }
}
