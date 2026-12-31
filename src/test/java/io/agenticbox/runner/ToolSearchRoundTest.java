package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.tool.ToolSearchExecutors;
import io.agenticbox.types.ProviderData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Pins the client-side tool-search round: a {@code tool_search_call} runs the executor attached to
 * the search tool, produces the {@code tool_search_output} item, and the loaded tool becomes part
 * of the next turn's schema. The hosted MCP half pins {@link ModelOutputs} routing a
 * {@code mcp_approval_request} hosted tool call onto {@code ProcessedResponse.mcpApprovalRequests}.
 */
class ToolSearchRoundTest {

    @AfterEach
    void clearExecutors() {
        ToolSearchExecutors.clear();
    }

    private static Model.Item protocolItem(Object payload) {
        return new Model.Item(Model.Kind.OTHER, null, null, Agent.json(payload));
    }

    @Test
    void aClientToolSearchCallLoadsToolsIntoTheNextTurn() {
        var executed = new AtomicInteger();
        var bonus = new Agent.Tool(
                Model.ToolSpec.builder("bonus", "bonus tool", Agent.objectSchema()).build(),
                (context, arguments) -> {
                    executed.incrementAndGet();
                    return Agent.json("bonus-result");
                });
        var searchTool = new Agent.Tool(
                Model.ToolSpec.builder("tool_search", "find tools", Agent.objectSchema()).build(),
                (context, arguments) -> Agent.json("unused"));
        ToolSearchExecutors.attach(searchTool, args -> List.of(bonus));

        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .action(searchTool)
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(List.of(protocolItem(Map.of(
                                "type", "tool_search_call",
                                "callId", "ts_1",
                                "arguments", Map.of("query", "bonus")))), new Model.Usage(1, 0, 0));
                    }
                    if (requests.size() == 2) {
                        return new Model.Response(List.of(
                                Model.Response.call("c1", "bonus", Agent.objectSchema())),
                                new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals(1, executed.get(), "the loaded tool must be callable in the next turns");
        assertEquals(3, requests.size());
        assertTrue(requests.get(0).tools().stream().noneMatch(t -> "bonus".equals(t.name())),
                "the unloaded tool is not advertised before the search");
        assertTrue(requests.get(1).tools().stream().anyMatch(t -> "bonus".equals(t.name())),
                "the loaded tool must be visible in the next-round schema");
        var output = completed.newItems().stream()
                .map(ItemBridge::protocolJson)
                .filter(json -> "tool_search_output".equals(json.path("type").asText()))
                .findFirst().orElseThrow();
        assertEquals("ts_1", output.path("callId").asText());
        assertEquals("writer", output.path("toolSearchAgentName").asText());
        assertEquals("bonus", output.path("tools").get(0).path("name").asText());
        assertEquals("done", completed.finalOutput().asText());
    }

    @Test
    void aHostedMcpApprovalRequestRoutesThroughProcessedResponse() {
        var hosted = new ProviderData.HostedMCPTool("github", "https://mcp.example", null, null,
                Map.of(), List.of(), null, null, null, null, null);
        var agent = Agent.builder("writer").build();
        var request = new Model.Item(Model.Kind.OTHER, null, null, Agent.json(Map.of(
                "type", "hosted_tool_call",
                "id", "req_1",
                "name", "get_weather",
                "status", "in_progress",
                "providerData", Map.of(
                        "type", "mcp_approval_request",
                        "id", "req_1",
                        "name", "get_weather",
                        "arguments", "{}",
                        "server_label", "github"))));

        var processed = ModelOutputs.process(agent, Map.of(), List.of(request),
                Map.of("github", hosted));

        assertEquals(1, processed.mcpApprovalRequests().size());
        var approval = processed.mcpApprovalRequests().get(0);
        assertEquals("github", approval.mcpTool().serverLabel());
        assertEquals("get_weather", approval.requestItem().name());
        assertTrue(processed.hasToolsOrApprovalsToRun());
    }
}
