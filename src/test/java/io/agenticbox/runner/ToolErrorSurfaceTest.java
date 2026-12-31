package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.types.ModelItem;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Ports the tool error enums, formatter contract, and compaction validation. */
class ToolErrorSurfaceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void toolErrorKindsRoundTrip() {
        assertEquals("approval_rejected", ToolErrorKind.APPROVAL_REJECTED.wireValue());
        assertEquals("tool_not_found", ToolErrorKind.TOOL_NOT_FOUND.wireValue());
        assertEquals(ToolErrorKind.TOOL_NOT_FOUND, ToolErrorKind.fromWire("tool_not_found"));
        assertThrows(IllegalArgumentException.class, () -> ToolErrorKind.fromWire("boom"));
    }

    @Test
    void toolNotFoundBehaviorsRoundTrip() {
        assertEquals("raise_error", ToolNotFoundBehavior.RAISE_ERROR.wireValue());
        assertEquals("return_error_to_model", ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL.wireValue());
        assertEquals(ToolNotFoundBehavior.RETURN_ERROR_TO_MODEL,
                ToolNotFoundBehavior.fromWire("return_error_to_model"));
        assertThrows(IllegalArgumentException.class,
                () -> ToolNotFoundBehavior.fromWire("ignore"));
    }

    @Test
    void formatterArgsNormaliseMissingStrings() {
        ToolErrorFormatterArgs args = new ToolErrorFormatterArgs(
                ToolErrorKind.APPROVAL_REJECTED, ToolErrorFormatterArgs.ToolType.FUNCTION,
                null, null, null, null);
        assertEquals("", args.toolName());
        assertEquals("", args.callId());
        assertEquals("", args.defaultMessage());
        assertNull(args.runContext());
        assertThrows(NullPointerException.class, () -> new ToolErrorFormatterArgs(
                null, ToolErrorFormatterArgs.ToolType.SHELL, "t", "c", "m", null));
    }

    @Test
    void toolTypesMatchTheReferenceStrings() {
        assertEquals("function", ToolErrorFormatterArgs.ToolType.FUNCTION.wireValue());
        assertEquals("apply_patch", ToolErrorFormatterArgs.ToolType.APPLY_PATCH.wireValue());
        assertEquals(ToolErrorFormatterArgs.ToolType.COMPUTER,
                ToolErrorFormatterArgs.ToolType.fromWire("computer"));
    }

    @Test
    void formattersMayReturnNullToKeepTheDefaultMessage() throws Exception {
        ToolErrorFormatter formatter = args -> null;
        assertNull(formatter.format(new ToolErrorFormatterArgs(
                ToolErrorKind.TOOL_NOT_FOUND, ToolErrorFormatterArgs.ToolType.FUNCTION,
                "lookup", "call-1", "Tool not found", null)));

        ToolErrorFormatter overriding = args -> "custom: " + args.toolName();
        assertEquals("custom: lookup", overriding.format(new ToolErrorFormatterArgs(
                ToolErrorKind.TOOL_NOT_FOUND, ToolErrorFormatterArgs.ToolType.FUNCTION,
                "lookup", "call-1", "Tool not found", null)));
    }

    @Test
    void validCompactionItemsPass() {
        CompactionItems.assertValidCompactionItems(List.of(
                new ModelItem.CompactionItem("c1", "encrypted-blob", null, null)));
        CompactionItems.assertValidCompactionItems(List.of());
        CompactionItems.assertValidCompactionItems(null);
        CompactionItems.assertValidCompactionItems(List.of("unrelated", JSON.createObjectNode()));
    }

    @Test
    void blankTypedCompactionContentIsRejected() {
        CompactionItemValidationError error = assertThrows(CompactionItemValidationError.class,
                () -> CompactionItems.assertValidCompactionItems(List.of(
                        new ModelItem.CompactionItem(null, " ", null, null))));
        assertEquals("Compaction item missing encrypted_content", error.getMessage());
    }

    @Test
    void rawCompactionNodesWithoutContentAreRejected() {
        ObjectNode missing = JSON.createObjectNode().put("type", "compaction");
        assertThrows(CompactionItemValidationError.class,
                () -> CompactionItems.assertValidCompactionItems(List.of(missing)));

        ObjectNode present = JSON.createObjectNode().put("type", "compaction")
                .put("encrypted_content", "blob");
        CompactionItems.assertValidCompactionItems(List.of(present));
        assertTrue(present.get("encrypted_content").isTextual());
    }
}
