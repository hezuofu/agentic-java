package io.agenticbox.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Function tool namespaces, mirroring toolNamespace() in tool.ts. */
class ToolNamespacesTest {

    private static Agent.Tool tool(String name) {
        return new Agent.Tool(new Model.ToolSpec(name, "desc", Agent.objectSchema()),
            (context, arguments) -> arguments);
    }

    private static ToolNamespaces.Options options(String name, String description,
                                                  Agent.Tool... tools) {
        return new ToolNamespaces.Options(name, description, List.of(tools));
    }

    @Test
    void attachingCopiesTheToolsAndLeavesTheOriginalsAlone() {
        Agent.Tool original = tool("search");

        List<Agent.Tool> namespaced = ToolNamespaces.attach(options("docs", "Docs tools", original));

        assertEquals(1, namespaced.size());
        assertEquals("docs", ToolNamespaces.namespaceOf(namespaced.get(0)));
        assertEquals("Docs tools", ToolNamespaces.descriptionOf(namespaced.get(0)));
        assertNull(ToolNamespaces.namespaceOf(original),
            "the input tool must not be mutated");
        assertEquals("search", namespaced.get(0).spec().name());
        assertTrue(namespaced.get(0).spec().inputSchema().isObject());
    }

    @Test
    void providerDataIsMergedNotReplaced() {
        Agent.Tool withProviderData = new Agent.Tool(
            new Model.ToolSpec("search", "desc", Agent.objectSchema(), true, false,
                Agent.json(Map.of("owner", "platform")), List.of(), null),
            (context, arguments) -> arguments);

        Agent.Tool namespaced = ToolNamespaces.attach(options("docs", "Docs", withProviderData)).get(0);

        assertEquals("platform", namespaced.spec().providerData().get("owner").asText());
        assertEquals("docs", namespaced.spec().providerData().get("namespace").asText());
    }

    @Test
    void namespaceNamesAreNormalized() {
        Agent.Tool namespaced = ToolNamespaces.attach(options("my docs!", "Docs", tool("search"))).get(0);
        assertEquals("my_docs_", ToolNamespaces.namespaceOf(namespaced));
        assertEquals("my_docs_", ToolNamespaces.toFunctionToolName("my docs!"));
    }

    @Test
    void aToolNamedLikeItsNamespaceIsRejected() {
        UserError error = assertThrows(UserError.class,
            () -> ToolNamespaces.attach(options("docs", "Docs", tool("docs"))));
        assertEquals("toolNamespace() does not allow a tool named \"docs\" inside namespace "
            + "\"docs\" because Responses self-namespaced calls would be ambiguous.", error.getMessage());
    }

    @Test
    void blankMetadataIsRejectedWithNamedMessages() {
        UserError nameError = assertThrows(UserError.class,
            () -> ToolNamespaces.attach(options("   ", "Docs", tool("search"))));
        assertEquals("toolNamespace() requires a non-empty namespace name.", nameError.getMessage());

        UserError descriptionError = assertThrows(UserError.class,
            () -> ToolNamespaces.attach(options("docs", " ", tool("search"))));
        assertEquals("toolNamespace() requires a non-empty description because the Responses API "
            + "requires namespace descriptions.", descriptionError.getMessage());
    }

    @Test
    void onlyFunctionToolsAreAccepted() {
        // 用可含 null 的列表把"非函数工具"送进校验：JVM 签名挡住了 handoff，null 是唯一能表达
        // TS 里 `tool?.type !== 'function'` 的路径。
        UserError error = assertThrows(UserError.class,
            () -> ToolNamespaces.attach(new ToolNamespaces.Options("docs", "Docs",
                java.util.Collections.singletonList(null))));
        assertEquals("toolNamespace() only supports FunctionTool instances.", error.getMessage());
    }

    @Test
    void toFunctionToolNameKeepsAlphanumericsOnly() {
        assertEquals("a_b_c", ToolNamespaces.toFunctionToolName("a b\tc"));
        assertEquals("snake_case_1", ToolNamespaces.toFunctionToolName("snake case 1"));
        assertThrows(IllegalArgumentException.class, () -> ToolNamespaces.toFunctionToolName(""));
        assertThrows(IllegalArgumentException.class, () -> ToolNamespaces.toFunctionToolName(null));
    }
}
