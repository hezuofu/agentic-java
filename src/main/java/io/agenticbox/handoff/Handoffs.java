package io.agenticbox.handoff;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.utils.ToolNames;
import java.util.List;
import java.util.Objects;

/**
 * Handoff naming and transfer-message helpers, mirroring the free functions in
 * {@code src/handoff.ts}.
 *
 * <p>The Java {@link Agent.Handoff} record stores the target agent by name and the tool spec by
 * value, so these helpers take the name/description they need instead of an {@code Agent}
 * instance. Everything else — the {@code transfer_to_} prefix, the JSON transfer message, and the
 * description template — is byte-for-byte identical to the TypeScript output.</p>
 */
public final class Handoffs {
    private Handoffs() {}

    /**
     * The tool output handed back to the model that requested the transfer, i.e.
     * {@code {"assistant":"<name>"}}.
     */
    public static String getTransferMessage(String agentName) {
        Objects.requireNonNull(agentName, "agentName");
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("assistant", agentName);
        return node.toString();
    }

    /** {@link #getTransferMessage(String)} for an agent instance. */
    public static String getTransferMessage(Agent agent) {
        Objects.requireNonNull(agent, "agent");
        return getTransferMessage(agent.name());
    }

    /** The default handoff tool name: {@code transfer_to_<function tool }. */
    public static String defaultHandoffToolName(String agentName) {
        Objects.requireNonNull(agentName, "agentName");
        return "transfer_to_" + ToolNames.toFunctionToolName(agentName);
    }

    /**
     * The default handoff tool description. An absent {@code handoffDescription} contributes an
     * empty string, so the trailing sentence is still present, exactly as TypeScript renders it.
     */
    public static String defaultHandoffToolDescription(String agentName, String handoffDescription) {
        Objects.requireNonNull(agentName, "agentName");
        return "Handoff to the " + agentName + " agent to handle the request. "
                + (handoffDescription == null ? "" : handoffDescription);
    }

    /** The default handoff tool description for an agent instance. */
    public static String defaultHandoffToolDescription(Agent agent) {
        Objects.requireNonNull(agent, "agent");
        return defaultHandoffToolDescription(agent.name(), null);
    }

    /**
     * Returns a handoff that already targets this agent, or builds the default one.
     *
     * <p>{@code getHandoff} in TypeScript accepts either an {@code Agent} or a {@code Handoff}
     * and returns a handoff in both cases. Java overloads on the argument type instead of
     * branching at runtime, since the two are unrelated types here.</p>
     */
    public static Agent.Handoff getHandoff(Agent.Handoff handoff) {
        return Objects.requireNonNull(handoff, "handoff");
    }

    /** Builds the default handoff for {@code agent} with no filter, guardrail, or enable check. */
    public static Agent.Handoff getHandoff(Agent agent) {
        Objects.requireNonNull(agent, "agent");
        return defaultHandoff(agent, null);
    }

    /**
     * Builds the default handoff for {@code agent}: a {@code transfer_to_*} tool with the standard
     * description, an empty object input schema, and a filter.
     */
    public static Agent.Handoff defaultHandoff(Agent agent, Agent.HistoryFilter filter) {
        Objects.requireNonNull(agent, "agent");
        String toolName = defaultHandoffToolName(agent.name());
        var spec = new io.agenticbox.Model.ToolSpec(
                toolName,
                defaultHandoffToolDescription(agent.name(), null),
                Agent.objectSchema());
        return new Agent.Handoff(spec, agent.name(), null, filter, null);
    }

    /**
     * Data passed to a handoff filter, mirroring {@code HandoffInputData}.
     *
     * <p>{@code inputHistory} keeps the two TypeScript shapes ({@code string} or item array) as a
     * sealed union so a filter can branch without casting.</p>
     */
    public record HandoffInputData(InputHistory inputHistory, List<Object> preHandoffItems,
                                   List<Object> newItems, Object runContext) {

        public HandoffInputData {
            Objects.requireNonNull(inputHistory, "inputHistory");
            preHandoffItems = preHandoffItems == null ? List.of() : List.copyOf(preHandoffItems);
            newItems = newItems == null ? List.of() : List.copyOf(newItems);
        }

        /** Convenience factory for a textual input history. */
        public static HandoffInputData of(String inputHistory) {
            return new HandoffInputData(new InputHistory.Text(inputHistory), List.of(), List.of(), null);
        }

        /** The {@code inputHistory} union: a plain string, or a list of input items. */
        interface InputHistory {
            /** {@code string}. */
            record Text(String value) implements InputHistory {
                public Text {
                    Objects.requireNonNull(value, "value");
                }
            }

            /** {@code AgentInputItem[]}. */
            record Items(List<Object> value) implements InputHistory {
                public Items {
                    value = value == null ? List.of() : List.copyOf(value);
                }
            }
        }
    }
}
