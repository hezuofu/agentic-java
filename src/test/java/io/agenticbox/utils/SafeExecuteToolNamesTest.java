package io.agenticbox.utils;

import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;
import org.junit.jupiter.api.Test;

class SafeExecuteToolNamesTest {

    @Test
    void safeExecuteCapturesValue() {
        SafeExecute.Result<Integer> result = SafeExecute.safeExecute(() -> 7);
        assertNull(result.error());
        assertEquals(7, result.value());
    }

    @Test
    void safeExecuteCapturesError() {
        SafeExecute.Result<String> result = SafeExecute.safeExecute(() -> {
            throw new IllegalStateException("boom");
        });
        assertNotNull(result.error());
        assertEquals("boom", result.error().getMessage());
        assertNull(result.value());
    }

    @Test
    void safeExecuteAllowsNullValue() {
        SafeExecute.Result<Object> result = SafeExecute.safeExecute(() -> null);
        assertNull(result.error());
        assertNull(result.value());
    }

    @Test
    void toFunctionToolNameNormalizes() {
        assertEquals("hello_world", ToolNames.toFunctionToolName("hello world"));
        assertEquals("a_b_c", ToolNames.toFunctionToolName("a-b!c"));
        assertEquals("abc", ToolNames.toFunctionToolName("abc"));
        assertEquals("___", ToolNames.toFunctionToolName("!!!"));
    }

    @Test
    void toFunctionToolNameRejectsEmpty() {
        assertThrows(IllegalArgumentException.class, () -> ToolNames.toFunctionToolName(""));
        assertThrows(NullPointerException.class, () -> ToolNames.toFunctionToolName(null));
    }

    @Test
    void normalizeToolAllowedCallers() {
        assertNull(ToolAllowedCallers.normalize(null, "t"));
        assertEquals(List.of(Model.ToolAllowedCaller.DIRECT, Model.ToolAllowedCaller.PROGRAMMATIC),
                ToolAllowedCallers.normalize(
                        List.of(Model.ToolAllowedCaller.DIRECT, Model.ToolAllowedCaller.PROGRAMMATIC), "t"));
    }

    @Test
    void normalizeToolAllowedCallersRejectsEmptyAndDuplicates() {
        assertThrows(UserError.class, () -> ToolAllowedCallers.normalize(List.of(), "t"));
        assertThrows(UserError.class, () -> ToolAllowedCallers.normalize(
                List.of(Model.ToolAllowedCaller.DIRECT, Model.ToolAllowedCaller.DIRECT), "t"));
    }
}
