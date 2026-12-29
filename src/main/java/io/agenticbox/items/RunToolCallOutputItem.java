package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import io.agenticbox.utils.SmartString;
import java.util.Objects;
import java.util.Set;

/**
 * A tool call output (result) item, mirroring {@code RunToolCallOutputItem} from
 * {@code items.ts}.
 *
 * <p>In TypeScript the {@code rawItem} union is
 * {@code FunctionCallResultItem | ComputerCallResultItem | ShellCallResultItem |
 * ApplyPatchCallResultItem | ProgramCallResultItem}. Java records cannot retroactively
 * implement an items-package interface, so {@code rawItem} is typed as {@link ModelItem} and the
 * constructor enforces the same union via the protocol {@code type} discriminator.
 *
 * <p>The TypeScript {@code _compactionApprovalId} field is {@code @internal} declared-only
 * execution state and is not exposed here.
 */
public final class RunToolCallOutputItem extends RunItemBase {

    /** The protocol {@code type} discriminators allowed by the TypeScript rawItem union. */
    private static final Set<String> ALLOWED_TYPES = Set.of(
            "function_call_result",
            "computer_call_result",
            "shell_call_output",
            "apply_patch_call_output",
            "program_output");

    private final Agent agent;
    private final Object output;
    private final JsonNode customData;
    private final String executionStatus;

    public RunToolCallOutputItem(ModelItem rawItem, Agent agent, Object output,
                                 JsonNode customData, String executionStatus) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
        if (rawItem != null && !ALLOWED_TYPES.contains(rawItem.type())) {
            throw new IllegalArgumentException(
                    "Unsupported tool call output item type: " + rawItem.type());
        }
        this.output = output instanceof JsonNode node ? node.deepCopy() : output;
        this.customData = customData == null ? null : customData.deepCopy();
        this.executionStatus = executionStatus;
        if (executionStatus != null && !"executed".equals(executionStatus)) {
            throw new IllegalArgumentException("executionStatus must be \"executed\"");
        }
    }

    /** Mirrors the optional {@code customData}/{@code executionStatus} constructor parameters. */
    public RunToolCallOutputItem(ModelItem rawItem, Agent agent, Object output) {
        this(rawItem, agent, output, null, null);
    }

    @Override
    public String type() {
        return "tool_call_output_item";
    }

    @Override
    public ModelItem rawItem() {
        return super.rawItem();
    }

    /** The agent that produced the tool call output. */
    public Agent agent() {
        return agent;
    }

    /** The raw tool output value ({@code string} or an arbitrary object). */
    public Object output() {
        return output;
    }

    /** Normalized tool-output custom data, or {@code null} when absent. */
    public JsonNode customData() {
        return customData == null ? null : customData.deepCopy();
    }

    /** The execution status ({@code "executed"} when set), or {@code null} when absent. */
    public String executionStatus() {
        return executionStatus;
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
        node.put("output", SmartString.toSmartString(output));
        ItemSupport.putNode(node, "customData", customData);
        ItemSupport.putText(node, "executionStatus", executionStatus);
        return node;
    }

    /**
     * Reconstructs a tool call output item from its serialized JSON. The serialized {@code output}
     * is a smart string (mirroring {@code toJSON()}), so the original non-string value cannot be
     * recovered; it is returned as that string.
     */
    public static RunToolCallOutputItem fromJson(JsonNode node, Agent agent) {
        ModelItem rawItem = ItemSupport.protocolItem(node.get("rawItem"));
        Object output = ItemSupport.optText(node, "output");
        JsonNode customData = ItemSupport.optNode(node, "customData");
        String executionStatus = ItemSupport.optText(node, "executionStatus");
        return new RunToolCallOutputItem(rawItem, agent, output, customData, executionStatus);
    }
}
