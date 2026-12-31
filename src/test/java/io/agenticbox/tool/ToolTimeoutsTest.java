package io.agenticbox.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.Test;

/** Mirrors invokeFunctionToolWithTimeout's deadline validation. */
class ToolTimeoutsTest {

    @Test
    void nullDeadlineRunsUnbounded() throws Exception {
        assertEquals("ok", ToolTimeouts.call("t", null, () -> TextNode.valueOf("ok"), () -> false)
            .asText());
    }

    @Test
    void nonPositiveDeadlineIsRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> ToolTimeouts.call("t", 0L, () -> TextNode.valueOf("ok"), () -> false));
        assertEquals("Function tool 't' timeoutMs must be greater than 0.", error.getMessage());
    }

    @Test
    void deadlinesAboveTheSignedIntMaximumAreRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> ToolTimeouts.call("t", ToolTimeouts.MAX_FUNCTION_TOOL_TIMEOUT_MS + 1,
                () -> TextNode.valueOf("ok"), () -> false));
        assertEquals("Function tool 't' timeoutMs must be less than or equal to 2147483647.",
            error.getMessage());
    }
}
