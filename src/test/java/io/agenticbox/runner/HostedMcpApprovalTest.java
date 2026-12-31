package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.tools.hosted.HostedMcpTool;
import io.agenticbox.types.ProviderData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins the hosted MCP approval flow: an {@code mcp_approval_request} parks the run for a human
 * decision like a function approval, the resume decision (or the tool's {@code onApproval}
 * callback) answers it with an {@code mcp_approval_response} item, and the next model turn sees
 * that answer.
 */
class HostedMcpApprovalTest {

    private static Model.Item protocolItem(Object payload) {
        return new Model.Item(Model.Kind.OTHER, null, null, Agent.json(payload));
    }

    private static Model.Item approvalRequest(String requestId, String toolName) {
        return protocolItem(Map.of(
                "type", "hosted_tool_call",
                "callId", "hc_" + requestId,
                "status", "in_progress",
                "name", "hosted_mcp",
                "providerData", Map.of(
                        "type", "mcp_approval_request",
                        "id", requestId,
                        "name", toolName,
                        "arguments", "{}",
                        "server_label", "srv")));
    }

    private static com.fasterxml.jackson.databind.JsonNode approvalResponse(List<Model.Request> requests) {
        return requests.get(1).history().stream()
                .map(ItemBridge::protocolJson)
                .filter(json -> "mcp_approval_response".equals(json.path("name").asText()))
                .findFirst().orElseThrow();
    }

    @Test
    void anUndecidedApprovalRequestParksTheRunUntilTheResumeDecision() {
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .action(HostedMcpTool.server("srv", "https://mcp.example.com"))
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(
                                List.of(approvalRequest("appr_1", "get_weather")),
                                new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();

        var runner = new Runner(List.of(agent));
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        assertEquals(1, requests.size(), "the run must not call the model again while parked");

        var completed = assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), true));
        assertEquals("done", completed.finalOutput().asText());

        var response = approvalResponse(requests);
        assertEquals("appr_1", response.path("providerData").path("approval_request_id").asText());
        assertTrue(response.path("providerData").path("approve").asBoolean());
    }

    @Test
    void aRejectedResumeCarriesTheRejectionReason() {
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .action(HostedMcpTool.server("srv", "https://mcp.example.com"))
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(
                                List.of(approvalRequest("appr_2", "delete_file")),
                                new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();

        var runner = new Runner(List.of(agent));
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", "start"));
        runner.resume(paused.checkpoint(),
                Runner.ApprovalDecision.reject("not allowed", false));

        var response = approvalResponse(requests);
        assertTrue(response.path("providerData").path("approve").asBoolean() == false);
        assertEquals("not allowed", response.path("providerData").path("reason").asText());
    }

    @Test
    void theOnApprovalCallbackResolvesTheRequestWithoutParking() {
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .action(HostedMcpTool.builder()
                        .serverLabel("srv")
                        .serverUrl("https://mcp.example.com")
                        .requireApproval(com.fasterxml.jackson.databind.node.TextNode.valueOf("always"))
                        .onApproval((context, data) ->
                                new ProviderData.HostedMCPApprovalFunction.ApprovalResult(true, null))
                        .build())
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(
                                List.of(approvalRequest("appr_3", "get_weather")),
                                new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));
        assertEquals("done", completed.finalOutput().asText());
        assertEquals(2, requests.size(), "the callback answered in-run, so no park happened");
        assertTrue(approvalResponse(requests).path("providerData").path("approve").asBoolean());
    }

    @Test
    void aRequestForAnUnknownServerFailsWithTheReferenceMessage() {
        var agent = Agent.builder("writer")
                .model(request -> new Model.Response(
                        List.of(approvalRequest("appr_4", "get_weather")),
                        new Model.Usage(1, 0, 0)))
                .build();

        var failure = assertThrows(ModelBehaviorException.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));
        assertTrue(failure.getMessage().contains("MCP server (srv) not found in Agent (writer)"),
                failure.getMessage());
    }
}
