package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The union of items a model may emit as output (mirrors the TypeScript
 * {@code OutputModelItem} union from {@code types/protocol.ts}). This excludes user/system
 * messages and computer-call results, matching the TypeScript union.
 *
 * <p>The concrete items are nested records of {@link ModelItem}.
 */
public interface OutputModelItem extends ItemBase {

    /** The discriminated-union type discriminator. */
    String type();

    /** Serializes this output item to its JSON representation. */
    ObjectNode toJson();

    /** Parses an output model item by its {@code role}/{@code type} discriminator. */
    static OutputModelItem fromJson(JsonNode node) {
        String role = TypesJson.optText(node, "role");
        if ("assistant".equals(role)) {
            return ModelItem.AssistantMessageItem.fromJson(node);
        }
        String type = TypesJson.requireText(node, "type");
        switch (type) {
            case "program": return ModelItem.ProgramCallItem.fromJson(node);
            case "program_output": return ModelItem.ProgramCallResultItem.fromJson(node);
            case "hosted_tool_call": return ModelItem.HostedToolCallItem.fromJson(node);
            case "function_call": return ModelItem.FunctionCallItem.fromJson(node);
            case "tool_search_call": return ModelItem.ToolSearchCallItem.fromJson(node);
            case "tool_search_output": return ModelItem.ToolSearchOutputItem.fromJson(node);
            case "function_call_result": return ModelItem.FunctionCallResultItem.fromJson(node);
            case "computer_call": return ModelItem.ComputerUseCallItem.fromJson(node);
            case "shell_call": return ModelItem.ShellCallItem.fromJson(node);
            case "shell_call_output": return ModelItem.ShellCallResultItem.fromJson(node);
            case "apply_patch_call": return ModelItem.ApplyPatchCallItem.fromJson(node);
            case "apply_patch_call_output": return ModelItem.ApplyPatchCallResultItem.fromJson(node);
            case "reasoning": return ModelItem.ReasoningItem.fromJson(node);
            case "compaction": return ModelItem.CompactionItem.fromJson(node);
            case "unknown": return ModelItem.UnknownItem.fromJson(node);
            default:
                throw new IllegalArgumentException("Unknown output model item type: " + type);
        }
    }
}
