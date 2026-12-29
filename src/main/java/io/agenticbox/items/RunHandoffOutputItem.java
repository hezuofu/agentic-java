package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.Objects;

/**
 * A handoff output item recording a completed handoff, mirroring
 * {@code RunHandoffOutputItem} from {@code items.ts}.
 */
public final class RunHandoffOutputItem extends RunItemBase {

    private final Agent sourceAgent;
    private final Agent targetAgent;

    public RunHandoffOutputItem(ModelItem.FunctionCallResultItem rawItem,
                                Agent sourceAgent, Agent targetAgent) {
        super(rawItem);
        this.sourceAgent = Objects.requireNonNull(sourceAgent, "sourceAgent");
        this.targetAgent = Objects.requireNonNull(targetAgent, "targetAgent");
    }

    @Override
    public String type() {
        return "handoff_output_item";
    }

    @Override
    public ModelItem.FunctionCallResultItem rawItem() {
        return (ModelItem.FunctionCallResultItem) super.rawItem();
    }

    /** The agent that handed off. */
    public Agent sourceAgent() {
        return sourceAgent;
    }

    /** The agent that received the handoff. */
    public Agent targetAgent() {
        return targetAgent;
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("sourceAgent", ItemSupport.agentJson(sourceAgent));
        node.set("targetAgent", ItemSupport.agentJson(targetAgent));
        return node;
    }

    /** Reconstructs a handoff output item from its serialized JSON. */
    public static RunHandoffOutputItem fromJson(JsonNode node, Agent sourceAgent, Agent targetAgent) {
        ModelItem.FunctionCallResultItem rawItem =
                (ModelItem.FunctionCallResultItem) ItemSupport.protocolItem(node.get("rawItem"));
        return new RunHandoffOutputItem(rawItem, sourceAgent, targetAgent);
    }
}
