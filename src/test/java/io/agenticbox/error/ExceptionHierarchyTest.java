package io.agenticbox.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class ExceptionHierarchyTest {
    @Test
    void timeoutExposeStableMetadata() {
        var model = new ModelTimeoutException(1250, null);
        assertEquals("ETIMEDOUT", model.code());
        assertEquals(1250, model.timeoutMs());
        var tool = new ToolTimeoutException("search", 300);
        assertEquals("search", tool.toolName());
        assertEquals(300, tool.timeoutMs());
        assertInstanceOf(AgentsException.class, tool);
    }

    @Test
    void causesAreRetained() {
        var cause = new IllegalStateException("boom");
        var error = new ToolCallException("tool failed", cause);
        assertSame(cause, error.getCause());
        assertSame(cause, error.error());
    }

    @Test
    void refusalRetainsText() {
        var error = new ModelRefusalException("cannot answer");
        assertEquals("cannot answer", error.refusal());
        assertNull(error.getCause());
    }
}
