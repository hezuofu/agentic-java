package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.Objects;

/**
 * A tool search output item, mirroring {@code RunToolSearchOutputItem} from {@code items.ts}.
 */
public final class RunToolSearchOutputItem extends RunItemBase {

    private final Agent agent;

    public RunToolSearchOutputItem(ModelItem.ToolSearchOutputItem rawItem, Agent agent) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
    }

    @Override
    public String type() {
        return "tool_search_output_item";
    }

    @Override
    public ModelItem.ToolSearchOutputItem rawItem() {
        return (ModelItem.ToolSearchOutputItem) super.rawItem();
    }

    /** The agent that produced the tool search output. */
    public Agent agent() {
        return agent;
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        return node;
    }

    /** Reconstructs a tool search output item from its serialized JSON. */
    public static RunToolSearchOutputItem fromJson(JsonNode node, Agent agent) {
        ModelItem.ToolSearchOutputItem rawItem =
                (ModelItem.ToolSearchOutputItem) ItemSupport.protocolItem(node.get("rawItem"));
        return new RunToolSearchOutputItem(rawItem, agent);
    }
}
