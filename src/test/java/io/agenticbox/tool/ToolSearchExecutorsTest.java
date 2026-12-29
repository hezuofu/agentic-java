package io.agenticbox.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Client tool-search side table and runtime tool keys, mirroring tool.ts. */
class ToolSearchExecutorsTest {

    @AfterEach
    void clear() {
        ToolSearchExecutors.clear();
    }

    private static Agent.Tool tool(String name, Map<String, Object> providerData) {
        Model.ToolSpec spec = new Model.ToolSpec(name, "desc",
            Agent.objectSchema(), true, false,
            providerData == null ? null : Agent.json(providerData), List.of(), null);
        return new Agent.Tool(spec, (context, arguments) -> arguments);
    }

    @Test
    void executorsAreAttachedByIdentityAndNeverExposedOnTheSpec() {
        Agent.Tool tool = tool("search_docs", null);
        ToolSearchExecutors.Executor executor = args -> List.of();

        Agent.Tool returned = ToolSearchExecutors.attach(tool, executor);

        assertSame(tool, returned);
        assertSame(executor, ToolSearchExecutors.get(tool));
        assertNull(ToolSearchExecutors.get(tool("search_docs", null)),
            "an equal-looking tool must not inherit the executor");
        assertNull(tool.spec().providerData());
    }

    @Test
    void attachingNullDetaches() {
        Agent.Tool tool = tool("search_docs", null);
        ToolSearchExecutors.attach(tool, args -> List.of());
        ToolSearchExecutors.attach(tool, null);
        assertNull(ToolSearchExecutors.get(tool));
    }

    @Test
    void functionToolsUseTheirOwnName() {
        Agent.Tool tool = tool("lookup", null);
        assertEquals("lookup", ToolSearchExecutors.runtimeToolKey(tool));
    }

    @Test
    void mcpHostedToolsUseTheServerLabel() {
        Agent.Tool tool = tool("mcp_search",
            Map.of("type", "mcp", "server_label", "docs"));
        assertEquals("mcp:docs", ToolSearchExecutors.runtimeToolKey(tool));
    }

    @Test
    void blankServerLabelsFallBackToTheToolName() {
        Agent.Tool tool = tool("mcp_search", Map.of("type", "mcp", "server_label", ""));
        assertEquals("mcp_search", ToolSearchExecutors.runtimeToolKey(tool));

        Agent.Tool nonMcp = tool("hosted", Map.of("type", "web_search"));
        assertEquals("hosted", ToolSearchExecutors.runtimeToolKey(nonMcp));
    }

    @Test
    void handoffsHaveNoRuntimeKey() {
        Agent.Handoff handoff = new Agent.Handoff("transfer", "hand off", "billing");
        assertNull(ToolSearchExecutors.runtimeToolKey(handoff));
    }

    @Test
    void searchArgsCarryTheQuery() {
        ToolSearchExecutors.SearchArgs args =
            new ToolSearchExecutors.SearchArgs(null, "quarterly report");
        assertEquals("quarterly report", args.query());
        assertNotNull(JsonNodeFactory.instance.objectNode());
    }
}
