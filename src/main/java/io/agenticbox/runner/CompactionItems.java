package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.types.ModelItem;
import java.util.List;

/**
 * Input-item validation and normalisation helpers. Mirrors the pieces of
 * {@code runner/items.ts} that fit the JVM item model.
 */
public final class CompactionItems {

    private CompactionItems() {}

    /**
     * Throws when any compaction item lacks {@code encrypted_content}. Mirrors
     * {@code assertValidCompactionItems}.
     *
     * <p>Items may be {@link ModelItem} values, legacy {@link io.agenticbox.Model.Item} rows that
     * carry the compaction record in {@code data}, raw JSON nodes, or any other object (which is
     * ignored, since it cannot be a compaction item). A typed
     * {@link ModelItem.CompactionItem} with blank content is rejected here even though its
     * constructor only forbids null.</p>
     */
    public static void assertValidCompactionItems(List<?> items) {
        if (items == null) {
            return;
        }
        for (Object item : items) {
            if (!AgentInputItems.isCompactionItem(item)) {
                continue;
            }
            if (isBlankEncryptedContent(encryptedContent(item))) {
                throw new CompactionItemValidationError();
            }
        }
    }

    /** Reads the opaque payload from whichever carrier the compaction item arrived in. */
    private static String encryptedContent(Object item) {
        if (item instanceof ModelItem.CompactionItem compaction) {
            return compaction.encryptedContent();
        }
        if (item instanceof io.agenticbox.Model.Item legacy) {
            return textOrNull(legacy.data().get("encrypted_content"));
        }
        if (item instanceof JsonNode node) {
            return textOrNull(node.get("encrypted_content"));
        }
        return null;
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.textValue() : null;
    }

    private static boolean isBlankEncryptedContent(String value) {
        return value == null || value.isBlank();
    }
}
