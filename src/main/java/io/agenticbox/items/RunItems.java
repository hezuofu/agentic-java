package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import java.util.List;

/**
 * Static utility functions for run items, mirroring the free functions of {@code items.ts}.
 *
 * <p>{@code extractAllTextOutput} concatenates the text content of every message output item.
 */
public final class RunItems {

    private RunItems() {}

    /**
     * Extract all text output from a list of run items by concatenating the content of all
     * message output items.
     *
     * @param items the list of run items to extract text from
     * @return a string of all the text output from the run items
     */
    public static String extractAllTextOutput(List<RunItemBase> items) {
        StringBuilder text = new StringBuilder();
        for (RunItemBase item : items) {
            if (item instanceof RunMessageOutputItem messageOutput) {
                text.append(messageOutput.content());
            }
        }
        return text.toString();
    }

    /**
     * Reconstructs a run item from its serialized {@code toJson()} output, dispatching on the
     * {@code type} discriminator.
     *
     * <p>The supplied {@code agent} is used for every item that carries a single agent. Items
     * whose serialized form only contains {@code {name}} agent summaries cannot rebuild the full
     * agent configuration, so callers pass the live agent. {@code handoff_output_item} requires
     * both agents; use {@link #fromJson(JsonNode, Agent, Agent)} for it.
     *
     * @throws IllegalArgumentException for an unknown {@code type} or a {@code handoff_output_item}
     */
    public static RunItemBase fromJson(JsonNode node, Agent agent) {
        String type = ItemSupport.requireText(node, "type");
        switch (type) {
            case "input_item": return RunInputItem.fromJson(node, agent);
            case "message_output_item": return RunMessageOutputItem.fromJson(node, agent);
            case "tool_call_item": return RunToolCallItem.fromJson(node, agent);
            case "tool_search_call_item": return RunToolSearchCallItem.fromJson(node, agent);
            case "tool_search_output_item": return RunToolSearchOutputItem.fromJson(node, agent);
            case "tool_call_output_item": return RunToolCallOutputItem.fromJson(node, agent);
            case "reasoning_item": return RunReasoningItem.fromJson(node, agent);
            case "compaction_item": return RunCompactionItem.fromJson(node, agent);
            case "handoff_call_item": return RunHandoffCallItem.fromJson(node, agent);
            case "tool_approval_item": return RunToolApprovalItem.fromJson(node, agent);
            case "handoff_output_item":
                throw new IllegalArgumentException(
                        "handoff_output_item requires source and target agents; "
                                + "use fromJson(node, sourceAgent, targetAgent)");
            default:
                throw new IllegalArgumentException("Unknown run item type: " + type);
        }
    }

    /** Reconstructs a {@code handoff_output_item} from its serialized JSON. */
    public static RunHandoffOutputItem fromJson(JsonNode node, Agent sourceAgent, Agent targetAgent) {
        return RunHandoffOutputItem.fromJson(node, sourceAgent, targetAgent);
    }
}
