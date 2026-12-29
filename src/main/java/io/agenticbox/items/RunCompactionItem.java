package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.Objects;

/**
 * A compaction marker returned by a model, mirroring {@code RunCompactionItem} from
 * {@code items.ts}.
 */
public final class RunCompactionItem extends RunItemBase {

    private final Agent agent;

    public RunCompactionItem(ModelItem.CompactionItem rawItem, Agent agent) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
    }

    @Override
    public String type() {
        return "compaction_item";
    }

    @Override
    public ModelItem.CompactionItem rawItem() {
        return (ModelItem.CompactionItem) super.rawItem();
    }

    /** The agent that produced the compaction marker. */
    public Agent agent() {
        return agent;
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        return node;
    }

    /** Reconstructs a compaction item from its serialized JSON. */
    public static RunCompactionItem fromJson(JsonNode node, Agent agent) {
        ModelItem.CompactionItem rawItem =
                (ModelItem.CompactionItem) ItemSupport.protocolItem(node.get("rawItem"));
        return new RunCompactionItem(rawItem, agent);
    }
}
