package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.Content;
import io.agenticbox.types.ModelItem;
import java.util.Objects;

/**
 * A message output item produced by the model, mirroring {@code RunMessageOutputItem} from
 * {@code items.ts}.
 */
public final class RunMessageOutputItem extends RunItemBase {

    private final Agent agent;

    public RunMessageOutputItem(ModelItem.AssistantMessageItem rawItem, Agent agent) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
    }

    @Override
    public String type() {
        return "message_output_item";
    }

    @Override
    public ModelItem.AssistantMessageItem rawItem() {
        return (ModelItem.AssistantMessageItem) super.rawItem();
    }

    /** The agent that produced the message. */
    public Agent agent() {
        return agent;
    }

    /**
     * Extracts the concatenated text of all {@code output_text} content parts, mirroring the
     * TypeScript {@code content} getter.
     */
    public String content() {
        StringBuilder content = new StringBuilder();
        for (Content.AssistantContent part : rawItem().content()) {
            if (part instanceof Content.OutputText outputText) {
                content.append(outputText.text());
            }
        }
        return content.toString();
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        return node;
    }

    /** Reconstructs a message output item from its serialized JSON. */
    public static RunMessageOutputItem fromJson(JsonNode node, Agent agent) {
        ModelItem.AssistantMessageItem rawItem =
                (ModelItem.AssistantMessageItem) ItemSupport.protocolItem(node.get("rawItem"));
        return new RunMessageOutputItem(rawItem, agent);
    }
}
