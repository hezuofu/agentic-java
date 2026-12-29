package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The tool {@code call} item union (program, computer, shell, apply-patch, function and hosted
 * tool calls).
 *
 * <p>Mirrors the TypeScript {@code ToolCallItem} discriminated union on {@code type} from
 * {@code types/protocol.ts}. The concrete items are nested records of {@link ModelItem}.
 */
public interface ToolCallItem extends ItemBase {

    /** The discriminated-union type discriminator. */
    String type();

    /** Serializes this tool call item to its JSON representation. */
    ObjectNode toJson();

    /** Parses a tool call item by its {@code type} discriminator. */
    static ToolCallItem fromJson(JsonNode node) {
        String type = TypesJson.requireText(node, "type");
        switch (type) {
            case "program": return ModelItem.ProgramCallItem.fromJson(node);
            case "hosted_tool_call": return ModelItem.HostedToolCallItem.fromJson(node);
            case "function_call": return ModelItem.FunctionCallItem.fromJson(node);
            case "computer_call": return ModelItem.ComputerUseCallItem.fromJson(node);
            case "shell_call": return ModelItem.ShellCallItem.fromJson(node);
            case "apply_patch_call": return ModelItem.ApplyPatchCallItem.fromJson(node);
            default:
                throw new IllegalArgumentException("Unknown tool call item type: " + type);
        }
    }
}
