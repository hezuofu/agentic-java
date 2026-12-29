package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.Objects;

/**
 * A handoff call item, mirroring {@code RunHandoffCallItem} from {@code items.ts}. The wrapped
 * protocol item is the {@code function_call} carrying the handoff tool invocation.
 */
public final class RunHandoffCallItem extends RunItemBase {

    private final Agent agent;

    public RunHandoffCallItem(ModelItem.FunctionCallItem rawItem, Agent agent) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
    }

    @Override
    public String type() {
        return "handoff_call_item";
    }

    @Override
    public ModelItem.FunctionCallItem rawItem() {
        return (ModelItem.FunctionCallItem) super.rawItem();
    }

    /** The agent that initiated the handoff. */
    public Agent agent() {
        return agent;
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        return node;
    }

    /** Reconstructs a handoff call item from its serialized JSON. */
    public static RunHandoffCallItem fromJson(JsonNode node, Agent agent) {
        ModelItem.FunctionCallItem rawItem =
                (ModelItem.FunctionCallItem) ItemSupport.protocolItem(node.get("rawItem"));
        return new RunHandoffCallItem(rawItem, agent);
    }
}
