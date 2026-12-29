package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.Objects;
import java.util.UUID;

/**
 * An input item admitted while resuming a run, mirroring {@code RunInputItem} from
 * {@code items.ts}.
 */
public final class RunInputItem extends RunItemBase {

    private final Agent agent;
    private final String inputId;

    /** Mirrors {@code RunInputItem(rawItem, agent, inputId)} with {@code inputId} defaulted. */
    public RunInputItem(ModelItem rawItem, Agent agent, String inputId) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
        this.inputId = inputId;
    }

    /** Mirrors the TypeScript default {@code inputId = randomUUID()}. */
    public RunInputItem(ModelItem rawItem, Agent agent) {
        this(rawItem, agent, UUID.randomUUID().toString());
    }

    @Override
    public String type() {
        return "input_item";
    }

    @Override
    public ModelItem rawItem() {
        return super.rawItem();
    }

    /** The agent that owns the resumed run. */
    public Agent agent() {
        return agent;
    }

    /** The input id (a random UUID when not supplied, mirroring {@code randomUUID()}). */
    public String inputId() {
        return inputId;
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        node.put("inputId", inputId);
        return node;
    }

    /**
     * Reconstructs an input item from its serialized JSON. The {@code agent} must be supplied
     * by the caller because a serialized {@code {name}} summary cannot rebuild a full agent.
     * A missing {@code inputId} yields a fresh random UUID, matching the TypeScript default.
     */
    public static RunInputItem fromJson(JsonNode node, Agent agent) {
        String inputId = ItemSupport.optText(node, "inputId");
        ModelItem rawItem = ItemSupport.protocolItem(node.get("rawItem"));
        return inputId != null
                ? new RunInputItem(rawItem, agent, inputId)
                : new RunInputItem(rawItem, agent);
    }
}
