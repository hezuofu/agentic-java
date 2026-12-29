package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.Objects;

/**
 * A tool search call item, mirroring {@code RunToolSearchCallItem} from {@code items.ts}.
 */
public final class RunToolSearchCallItem extends RunItemBase {

    private final Agent agent;

    public RunToolSearchCallItem(ModelItem.ToolSearchCallItem rawItem, Agent agent) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
    }

    @Override
    public String type() {
        return "tool_search_call_item";
    }

    @Override
    public ModelItem.ToolSearchCallItem rawItem() {
        return (ModelItem.ToolSearchCallItem) super.rawItem();
    }

    /** The agent that produced the tool search call. */
    public Agent agent() {
        return agent;
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        return node;
    }

    /** Reconstructs a tool search call item from its serialized JSON. */
    public static RunToolSearchCallItem fromJson(JsonNode node, Agent agent) {
        ModelItem.ToolSearchCallItem rawItem =
                (ModelItem.ToolSearchCallItem) ItemSupport.protocolItem(node.get("rawItem"));
        return new RunToolSearchCallItem(rawItem, agent);
    }
}
