package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.Objects;

/**
 * A reasoning item produced by the model, mirroring {@code RunReasoningItem} from
 * {@code items.ts}.
 */
public final class RunReasoningItem extends RunItemBase {

    private final Agent agent;

    public RunReasoningItem(ModelItem.ReasoningItem rawItem, Agent agent) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
    }

    @Override
    public String type() {
        return "reasoning_item";
    }

    @Override
    public ModelItem.ReasoningItem rawItem() {
        return (ModelItem.ReasoningItem) super.rawItem();
    }

    /** The agent that produced the reasoning item. */
    public Agent agent() {
        return agent;
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        return node;
    }

    /** Reconstructs a reasoning item from its serialized JSON. */
    public static RunReasoningItem fromJson(JsonNode node, Agent agent) {
        ModelItem.ReasoningItem rawItem =
                (ModelItem.ReasoningItem) ItemSupport.protocolItem(node.get("rawItem"));
        return new RunReasoningItem(rawItem, agent);
    }
}
