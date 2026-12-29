package io.agenticbox.items;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.types.ModelItem;
import java.util.Objects;
import java.util.Set;

/**
 * A tool approval item, mirroring {@code RunToolApprovalItem} from {@code items.ts}.
 *
 * <p>In TypeScript the {@code rawItem} union is {@code FunctionCallItem | HostedToolCallItem |
 * ComputerUseCallItem | ShellCallItem | ApplyPatchCallItem}. Java records cannot retroactively
 * implement an items-package interface, so {@code rawItem} is typed as {@link ModelItem} and the
 * constructor enforces the same union via the protocol {@code type} discriminator.
 */
public final class RunToolApprovalItem extends RunItemBase {

    /** The protocol {@code type} discriminators allowed by the TypeScript rawItem union. */
    private static final Set<String> ALLOWED_TYPES = Set.of(
            "function_call",
            "hosted_tool_call",
            "computer_call",
            "shell_call",
            "apply_patch_call");

    private final Agent agent;
    private final String toolName;
    private final String functionToolStateKey;

    /**
     * Mirrors {@code RunToolApprovalItem(rawItem, agent, toolName?, functionToolStateKey?)}.
     * Omitted {@code toolName}/{@code functionToolStateKey} default from the raw item exactly as
     * in TypeScript.
     */
    public RunToolApprovalItem(ModelItem rawItem, Agent agent,
                               String toolName, String functionToolStateKey) {
        super(rawItem);
        this.agent = Objects.requireNonNull(agent, "agent");
        if (rawItem != null && !ALLOWED_TYPES.contains(rawItem.type())) {
            throw new IllegalArgumentException(
                    "Unsupported tool approval item type: " + rawItem.type());
        }
        this.toolName = toolName != null ? toolName : getDefaultApprovalToolName(rawItem);
        this.functionToolStateKey = functionToolStateKey != null
                ? functionToolStateKey
                : getDefaultApprovalFunctionToolStateKey(rawItem);
    }

    /** Mirrors the optional {@code toolName}/{@code functionToolStateKey} parameters. */
    public RunToolApprovalItem(ModelItem rawItem, Agent agent) {
        this(rawItem, agent, null, null);
    }

    @Override
    public String type() {
        return "tool_approval_item";
    }

    @Override
    public ModelItem rawItem() {
        return super.rawItem();
    }

    /** The agent requesting approval. */
    public Agent agent() {
        return agent;
    }

    /**
     * Explicit tool name used for approval tracking when not present on the raw item. Defaults
     * from the raw item (see {@link #getDefaultApprovalToolName}).
     */
    public String toolName() {
        return toolName;
    }

    /** Canonical function-tool key used by approval and resume state (may be {@code null}). */
    public String functionToolStateKey() {
        return functionToolStateKey;
    }

    /**
     * Returns the tool name if available on the raw item or provided explicitly, mirroring the
     * TypeScript {@code name} getter.
     */
    public String name() {
        if (toolName != null) {
            return toolName;
        }
        return ItemSupport.getStringProperty(rawItem(), "name");
    }

    /**
     * Returns the tool arguments, including hosted MCP approval arguments when available,
     * mirroring the TypeScript {@code arguments} getter.
     */
    public String arguments() {
        JsonNode providerData = rawItem() == null ? null : rawItem().providerData();
        JsonNode args = providerData == null ? null : providerData.get("arguments");
        if (args != null && args.isTextual()
                && ItemSupport.getHostedMcpApprovalRequestIdentity(rawItem()) != null) {
            return args.textValue();
        }
        if (rawItem() instanceof ModelItem.HostedToolCallItem hosted) {
            return hosted.arguments();
        }
        if (rawItem() instanceof ModelItem.FunctionCallItem functionCall) {
            return functionCall.arguments();
        }
        return null;
    }

    @Override
    public ObjectNode toJson() {
        ObjectNode node = baseJson();
        node.set("agent", ItemSupport.agentJson(agent));
        ItemSupport.putText(node, "toolName", toolName);
        ItemSupport.putText(node, "functionToolStateKey", functionToolStateKey);
        return node;
    }

    /** Reconstructs a tool approval item from its serialized JSON. */
    public static RunToolApprovalItem fromJson(JsonNode node, Agent agent) {
        ModelItem rawItem = ItemSupport.protocolItem(node.get("rawItem"));
        String toolName = ItemSupport.optText(node, "toolName");
        String functionToolStateKey = ItemSupport.optText(node, "functionToolStateKey");
        return new RunToolApprovalItem(rawItem, agent, toolName, functionToolStateKey);
    }

    /**
     * Mirrors {@code getDefaultApprovalToolName}: non-{@code function_call} items fall back to
     * their {@code name}; {@code function_call} items prefer the bare name when the namespace
     * equals the name, otherwise the qualified name (falling back to the raw name).
     */
    static String getDefaultApprovalToolName(ModelItem rawItem) {
        if (rawItem == null || !"function_call".equals(rawItem.type())) {
            return ItemSupport.getStringProperty(rawItem, "name");
        }
        String name = ItemSupport.getToolCallName(rawItem);
        String namespace = ItemSupport.getToolCallNamespace(rawItem);
        if (name != null && namespace != null && namespace.equals(name)) {
            return name;
        }
        String qualified = ItemSupport.getToolCallQualifiedName(rawItem);
        return qualified != null ? qualified : ItemSupport.getStringProperty(rawItem, "name");
    }

    /**
     * Mirrors {@code getDefaultApprovalFunctionToolStateKey}: only {@code function_call} items
     * derive a state key.
     */
    static String getDefaultApprovalFunctionToolStateKey(ModelItem rawItem) {
        if (rawItem == null || !"function_call".equals(rawItem.type())) {
            return null;
        }
        return ItemSupport.getFunctionToolStateKeyForCall(rawItem);
    }
}
