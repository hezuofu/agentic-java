package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The message item union ({@code system}/{@code assistant}/{@code user}).
 *
 * <p>Mirrors the TypeScript {@code MessageItem} discriminated union on {@code role} from
 * {@code types/protocol.ts}. The concrete items are nested records of {@link ModelItem}.
 */
public interface MessageItem extends ItemBase {

    /** The message role: {@code system}, {@code assistant} or {@code user}. */
    String role();

    /** Serializes this message to its JSON representation. */
    ObjectNode toJson();

    /** Parses a message item by its {@code role} discriminator. */
    static MessageItem fromJson(JsonNode node) {
        String role = TypesJson.requireText(node, "role");
        switch (role) {
            case "system": return ModelItem.SystemMessageItem.fromJson(node);
            case "assistant": return ModelItem.AssistantMessageItem.fromJson(node);
            case "user": return ModelItem.UserMessageItem.fromJson(node);
            default:
                throw new IllegalArgumentException("Unknown message role: " + role);
        }
    }
}
