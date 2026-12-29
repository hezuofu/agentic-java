package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import io.agenticbox.types.ToolCallItem;
import java.util.Objects;

/**
 * A tool call item produced by the model, mirroring {@code RunToolCallItem} from
 * {@code items.ts}.
 *
 * <p>The TypeScript {@code _compactionApprovalId} field is {@code @internal} execution-time
 * state (a declared-only field with no runtime value); it is deliberately not exposed here.
 *
 * <p>Java ergonomic note: the protocol {@code ToolCallItem} union interface is a sibling of
 * {@link ModelItem} (both extend {@code ItemBase}), not a subtype, so {@link #rawItem()} keeps
 * the {@link ModelItem} return type of {@link RunItemBase}. Use {@link #rawToolCallItem()} for
 * the typed tool-call view.
 */
public final class RunToolCallItem extends RunItemBase {

    private final Agent agent;
    private final String functionToolStateKey;

    public RunToolCallItem(ToolCallItem rawItem, Agent agent, String functionToolStateKey) {
        super((ModelItem) rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
        this.functionToolStateKey = functionToolStateKey;
    }

    /** Mirrors the optional {@code functionToolStateKey} constructor parameter. */
    public RunToolCallItem(ToolCallItem rawItem, Agent agent) {
        this(rawItem, agent, null);
    }

    @Override
    public String type() {
        return "tool_call_item";
    }

    /** The wrapped protocol tool call item. */
    public ToolCallItem rawToolCallItem() {
        return (ToolCallItem) super.rawItem();
    }

    /** The agent that produced the tool call. */
    public Agent agent() {
        return agent;
    }

    /**
     * Execution-time identity for an unqualified deferred function call, or {@code null} when
     * unset. Serialized only when present, mirroring the TypeScript conditional spread.
     */
    public String functionToolStateKey() {
        return functionToolStateKey;
    }

    /**
     * The tool name, or {@code "programmatic_tool_calling"} for {@code program} items, mirroring
     * the TypeScript {@code toolName} getter.
     */
    public String toolName() {
        if (rawItem() != null && "program".equals(rawItem().type())) {
            return "programmatic_tool_calling";
        }
        return ItemSupport.getStringProperty(rawItem(), "name");
    }

    /** The call id, preferring {@code callId} and falling back to {@code id}. */
    public String callId() {
        String callId = ItemSupport.getStringProperty(rawItem(), "callId");
        if (callId != null) {
            return callId;
        }
        return ItemSupport.getStringProperty(rawItem(), "id");
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        ItemSupport.putText(node, "functionToolStateKey", functionToolStateKey);
        return node;
    }

    /** Reconstructs a tool call item from its serialized JSON. */
    public static RunToolCallItem fromJson(JsonNode node, Agent agent) {
        ToolCallItem rawItem = (ToolCallItem) ItemSupport.protocolItem(node.get("rawItem"));
        String functionToolStateKey = ItemSupport.optText(node, "functionToolStateKey");
        return functionToolStateKey != null
                ? new RunToolCallItem(rawItem, agent, functionToolStateKey)
                : new RunToolCallItem(rawItem, agent);
    }
}
