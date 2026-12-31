package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.LinkedHashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What a tool search output loaded: bare function tools, namespaced ones, MCP descriptors, and the
 * provenance rule that stops a hosted MCP tool from being credited without a recorded discovery.
 */
class ToolSearchOutputsTest {
    private static com.fasterxml.jackson.databind.node.ObjectNode out(
            com.fasterxml.jackson.databind.JsonNode... toolNodes) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "tool_search_output").put("callId", "ts_1").put("status", "completed");
        var tools = node.putArray("tools");
        for (var tool : toolNodes) tools.add(tool);
        return node;
    }

    private static com.fasterxml.jackson.databind.JsonNode fn(String name, String namespace) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function").put("name", name);
        if (namespace != null) node.put("namespace", namespace);
        return node;
    }

    private static com.fasterxml.jackson.databind.JsonNode reference(String functionName,
                                                                    String namespace) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "tool_reference").put("functionName", functionName);
        if (namespace != null) node.put("namespace", namespace);
        return node;
    }

    private static com.fasterxml.jackson.databind.JsonNode mcpResult(String serverLabel) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "mcp").put("server_label", serverLabel);
        return node;
    }

    private static com.fasterxml.jackson.databind.JsonNode namespace(String name,
                                                                    com.fasterxml.jackson.databind.JsonNode... tools) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "namespace").put("name", name);
        var array = node.putArray("tools");
        for (var tool : tools) array.add(tool);
        return node;
    }

    private static com.fasterxml.jackson.databind.JsonNode functionCall(String name, String namespace) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call").put("name", name).put("callId", "c1").put("arguments", "{}");
        if (namespace != null) node.put("namespace", namespace);
        return node;
    }

    @Test
    void aBareFunctionIsLoadedUnderItsName() {
        var names = new LinkedHashSet<String>();

        ToolSearchOutputs.addLoadedToolNames(out(fn("measure", null)), names);

        assertEquals(List.of("measure"), List.copyOf(names));
    }

    @Test
    void aNamespacedFunctionKeepsItsNamespace() {
        var names = new LinkedHashSet<String>();

        ToolSearchOutputs.addLoadedToolNames(out(fn("run", "db")), names);

        assertEquals(List.of("db.run"), List.copyOf(names),
                "a namespaced tool is only known under its qualified name");
    }

    @Test
    void aToolReferenceAndNestedNamespaceAreResolved() {
        var nested = namespace("db", reference("run", null));
        var names = new LinkedHashSet<String>();

        ToolSearchOutputs.addLoadedToolNames(out(nested), names);

        assertEquals(List.of("db.run"), List.copyOf(names));
    }

    @Test
    void anMcpDescriptorLoadsItsServerLabel() {
        var names = new LinkedHashSet<String>();

        ToolSearchOutputs.addLoadedToolNames(out(mcpResult("files")), names);

        assertEquals(List.of("files"), List.copyOf(names));
    }

    @Test
    void aFunctionCallIsReplayableOnlyWhenItsNameIsLoaded() {
        var loaded = out(fn("measure", null));
        var missing = out(fn("other", null));

        assertTrue(ToolSearchOutputs.loadsRetainedCall(loaded, functionCall("measure", null)));
        assertFalse(ToolSearchOutputs.loadsRetainedCall(missing, functionCall("measure", null)));
    }

    @Test
    void aNamespacedCallMatchesItsQualifiedName() {
        var loaded = out(fn("run", "db"));
        var namespaceOnly = out(fn("run", null));

        assertTrue(ToolSearchOutputs.loadsRetainedCall(loaded, functionCall("run", "db")));
        assertFalse(ToolSearchOutputs.loadsRetainedCall(namespaceOnly, functionCall("run", "db")),
                "a namespace is part of the loaded identity");
    }

    @Test
    void aHostedMcpToolIsCreditedFromADescriptor() {
        var output = out(mcpResult("files"));
        var call = JsonNodeFactory.instance.objectNode();
        call.put("type", "hosted_tool_call").put("name", "read_file");
        var providerData = call.putObject("providerData");
        providerData.put("type", "mcp_call").put("server_label", "files");

        assertTrue(ToolSearchOutputs.loadsHostedMcpTool(output, "files", "read_file"));
        assertTrue(ToolSearchOutputs.loadsRetainedCall(output, call));
        assertFalse(ToolSearchOutputs.loadsHostedMcpTool(output, "other", "read_file"));
    }

    @Test
    void aHostedMcpToolWithoutRecordedProvenanceIsNotCredited() {
        var output = out(fn("other", null));
        var qualified = "mcp_files.read_file";
        var withProvenance = out(fn("other", null));
        var names = withProvenance.putArray("toolSearchMcpToolNames");
        names.add(qualified);
        var tools = withProvenance.withArray("tools");
        tools.add(namespace("mcp_files", fn("read_file", null)));

        assertFalse(ToolSearchOutputs.loadsHostedMcpTool(output, "files", "read_file"));
        assertTrue(ToolSearchOutputs.loadsHostedMcpTool(withProvenance, "files", "read_file"));
    }

    @Test
    void aClientSearchNamespaceNeverDescribesHostedMcpTools() {
        var output = out(namespace("mcp_files", fn("read_file", null)));
        output.put("execution", "client");

        assertFalse(ToolSearchOutputs.loadsHostedMcpTool(output, "files", "read_file"));
    }

    @Test
    void onlyCallsThatDependOnDiscoveryAreFlagged() {
        assertTrue(ToolSearchOutputs.isToolSearchDependentRetainedCall(functionCall("measure", null)));
        var mcpCall = JsonNodeFactory.instance.objectNode();
        mcpCall.put("type", "hosted_tool_call");
        mcpCall.putObject("providerData").put("type", "mcp_call").put("server_label", "files");
        assertTrue(ToolSearchOutputs.isToolSearchDependentRetainedCall(mcpCall));
        var hostedSearch = JsonNodeFactory.instance.objectNode();
        hostedSearch.put("type", "hosted_tool_call").put("name", "web_search_call");
        assertFalse(ToolSearchOutputs.isToolSearchDependentRetainedCall(hostedSearch),
                "a hosted search does not need a tool-search discovery");
    }
}
