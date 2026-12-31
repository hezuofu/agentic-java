package io.agenticbox.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Ports {@code ToolSearchCallArguments} / {@code ToolSearchOutputTool} from protocol.ts. */
class ToolSearchPayloadsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void callArgumentsExposeHostedQueryAndPaths() {
        var args = ToolSearchPayloads.CallArguments.of(
                json("{\"query\":\"calendar\",\"paths\":[\"/a\",\"/b\"]}"));
        assertEquals("calendar", args.query());
        assertEquals(List.of("/a", "/b"), args.paths());
    }

    @Test
    void callArgumentsKeepUnknownShapesVerbatim() {
        JsonNode raw = json("{\"custom\":{\"nested\":[1,2,3]}}");
        var args = ToolSearchPayloads.CallArguments.of(raw);
        assertNull(args.query());
        assertEquals(List.of(), args.paths());
        assertEquals(raw, args.toJson());
    }

    @Test
    void nullCallArgumentsBecomeJsonNull() {
        var args = ToolSearchPayloads.CallArguments.of(null);
        assertTrue(args.raw().isNull());
        assertTrue(args.toJson().isNull());
    }

    @Test
    void pathsIgnoreNonStringEntries() {
        var args = ToolSearchPayloads.CallArguments.of(json("{\"paths\":[\"/a\",3,null]}"));
        assertEquals(List.of("/a"), args.paths());
    }

    @Test
    void toolReferenceExposesNameAndNamespace() {
        var tool = ToolSearchPayloads.OutputTool.of(
                json("{\"type\":\"tool_reference\",\"functionName\":\"lookup\",\"namespace\":\"crm\"}"));
        assertTrue(tool.isToolReference());
        assertEquals("lookup", tool.functionName());
        assertEquals("crm", tool.namespace());
    }

    @Test
    void concreteDefinitionIsNotAToolReference() {
        var tool = ToolSearchPayloads.OutputTool.of(
                json("{\"type\":\"function\",\"name\":\"lookup\"}"));
        assertFalse(tool.isToolReference());
        assertEquals("function", tool.type());
        assertNull(tool.functionName());
        assertNull(tool.namespace());
    }

    @Test
    void outputToolRequiresAnObject() {
        assertThrows(IllegalArgumentException.class,
                () -> ToolSearchPayloads.OutputTool.of(json("[]")));
        assertThrows(NullPointerException.class,
                () -> ToolSearchPayloads.OutputTool.of(null));
    }

    @Test
    void listOfReadsTheToolsArrayAndSkipsNonObjects() {
        List<ToolSearchPayloads.OutputTool> tools = ToolSearchPayloads.OutputTool.listOf(
                json("[{\"type\":\"tool_reference\",\"functionName\":\"a\"},\"skip\","
                        + "{\"type\":\"tool_reference\",\"functionName\":\"b\"}]"));
        assertEquals(2, tools.size());
        assertEquals("a", tools.get(0).functionName());
        assertEquals("b", tools.get(1).functionName());
    }

    @Test
    void listOfToleratesMissingOrNonArrayPayloads() {
        assertTrue(ToolSearchPayloads.OutputTool.listOf(null).isEmpty());
        assertTrue(ToolSearchPayloads.OutputTool.listOf(json("{}")).isEmpty());
    }

    @Test
    void payloadsAreDefensivelyCopied() {
        ObjectNode raw = (ObjectNode) json("{\"query\":\"first\"}");
        var args = ToolSearchPayloads.CallArguments.of(raw);
        raw.put("query", "mutated");
        assertEquals("first", args.query());

        ObjectNode toolRaw = (ObjectNode) json("{\"type\":\"tool_reference\",\"functionName\":\"x\"}");
        var tool = ToolSearchPayloads.OutputTool.of(toolRaw);
        toolRaw.put("functionName", "changed");
        assertEquals("x", tool.functionName());
    }
}
