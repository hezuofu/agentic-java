package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.items.RunToolApprovalItem;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import io.agenticbox.tools.hosted.ApplyPatchTool;
import io.agenticbox.tools.hosted.ComputerAction;
import io.agenticbox.tools.hosted.ComputerTool;
import io.agenticbox.tools.hosted.ShellAction;
import io.agenticbox.tools.hosted.ShellTool;
import io.agenticbox.types.ModelItem;
import io.agenticbox.types.ProviderData;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Distributes one model response onto the execution lists of a {@link ProcessedResponse},
 * mirroring {@code processModelResponse} in {@code src/runner/modelOutputs.ts}.
 *
 * <p>This is the seam the Java runner uses for hosted dispatch: function calls resolve against the
 * agent's actions, hosted calls ({@code computer_call}, {@code shell_call},
 * {@code apply_patch_call}) resolve against the matching hosted tool, and hosted MCP approval
 * requests ({@code hosted_tool_call} with {@code providerData.type = 'mcp_approval_request'})
 * resolve against the hosted MCP servers known to the run (configured or discovered by
 * {@code tool_search}). The reference keeps its nine lists on {@code ProcessedResponse}; the Java
 * record carries the same lists so callers can keep reading them the same way.</p>
 */
public final class ModelOutputs {

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private ModelOutputs() {
    }

    /** Processes a model response against the agent's enabled actions. */
    public static ProcessedResponse process(Agent agent, Map<String, Agent.Action> actions,
                                           List<Model.Item> responseItems) {
        return process(agent, actions, responseItems, Map.of());
    }

    /**
     * Processes a model response, resolving hosted MCP approval requests against
     * {@code hostedMcpTools} (keyed by server label).
     */
    public static ProcessedResponse process(Agent agent, Map<String, Agent.Action> actions,
                                           List<Model.Item> responseItems,
                                           Map<String, ProviderData.HostedMCPTool> hostedMcpTools) {
        Objects.requireNonNull(agent, "agent");
        Map<String, Agent.Action> enabled = actions == null ? Map.of() : actions;
        Map<String, ProviderData.HostedMCPTool> mcpTools =
                hostedMcpTools == null ? Map.of() : hostedMcpTools;

        var newItems = new ArrayList<ModelItem>();
        var handoffs = new ArrayList<ProcessedResponse.HandoffRun>();
        var functions = new ArrayList<ProcessedResponse.FunctionRun>();
        var notFound = new ArrayList<ProcessedResponse.FunctionNotFound>();
        var computerActions = new ArrayList<ProcessedResponse.ComputerRun>();
        var shellActions = new ArrayList<ProcessedResponse.ShellRun>();
        var applyPatchActions = new ArrayList<ProcessedResponse.ApplyPatchRun>();
        var approvalRequests = new ArrayList<ProcessedResponse.MCPApprovalRequest>();
        var toolsUsed = new LinkedHashSet<String>();
        boolean hasHostedShellCall = false;
        boolean hasGeneratedToolSearchOutputs = false;

        for (var item : responseItems) {
            if (item.kind() == Model.Kind.TOOL_CALL) {
                ModelItem.FunctionCallItem call = functionCall(item);
                newItems.add(call);
                var action = enabled.get(item.name());
                if (action instanceof Agent.Tool tool) {
                    functions.add(new ProcessedResponse.FunctionRun(call, tool));
                    toolsUsed.add(tool.spec().name());
                } else if (action instanceof Agent.Handoff handoff) {
                    handoffs.add(new ProcessedResponse.HandoffRun(call, handoff));
                } else if (action == null) {
                    notFound.add(new ProcessedResponse.FunctionNotFound(call, item.name(), null));
                }
                // AgentTool actions are dispatched by the runner's own nested-run path.
                continue;
            }
            var protocol = ItemBridge.protocolJson(item);
            if (protocol == null || !protocol.isObject()) continue;
            String type = protocol.path("type").asText();
            switch (type) {
                case "computer_call" -> {
                    var tool = hosted(enabled, ComputerTool.class,
                            "Model produced computer action without a computer tool.");
                    computerActions.add(new ProcessedResponse.ComputerRun(
                            firstComputerAction(protocol), tool, decode(protocol)));
                }
                case "shell_call" -> {
                    var tool = hosted(enabled, ShellTool.class,
                            "Model produced shell action without a shell tool.");
                    var shellAction = ShellAction.fromJson(protocol.get("action"));
                    shellActions.add(new ProcessedResponse.ShellRun(
                            shellAction, tool, decode(protocol)));
                    toolsUsed.add(tool.name());
                    if (tool.isHosted() && isPendingShellStatus(protocol.path("status").asText(null))) {
                        hasHostedShellCall = true;
                    }
                }
                case "apply_patch_call" -> {
                    var tool = hosted(enabled, ApplyPatchTool.class,
                            "Model produced apply_patch action without an apply_patch tool.");
                    applyPatchActions.add(new ProcessedResponse.ApplyPatchRun(
                            ApplyPatchOperation.fromJson(protocol.get("operation")), tool,
                            decode(protocol)));
                    toolsUsed.add(tool.name());
                }
                case "shell_call_output" -> {
                    if (isPendingShellStatus(protocol.path("status").asText(null))) {
                        hasHostedShellCall = true;
                    }
                }
                case "tool_search_call" -> {
                    toolsUsed.add("tool_search");
                }
                case "hosted_tool_call" -> {
                    var providerData = protocol.path("providerData");
                    if ("mcp_approval_request".equals(providerData.path("type").asText())) {
                        var request = ProviderData.HostedMCPApprovalRequest.fromJson(providerData);
                        var mcpTool = mcpTools.get(request.serverLabel());
                        if (mcpTool == null) {
                            throw new ModelBehaviorException("MCP server (" + request.serverLabel()
                                    + ") not found in Agent (" + agent.name() + ")");
                        }
                        var raw = hostedApprovalRaw(providerData);
                        approvalRequests.add(new ProcessedResponse.MCPApprovalRequest(
                                new RunToolApprovalItem(raw, agent), mcpTool));
                        toolsUsed.add(request.name());
                    }
                }
                default -> { }
            }
            if (protocol.has("type")) {
                var decoded = decodeQuietly(protocol);
                if (decoded != null) newItems.add(decoded);
            }
        }

        return new ProcessedResponse(newItems, handoffs, functions, notFound, computerActions,
                shellActions, applyPatchActions, approvalRequests, List.copyOf(toolsUsed),
                hasHostedShellCall, hasGeneratedToolSearchOutputs);
    }

    private static <T> T hosted(Map<String, Agent.Action> enabled, Class<T> kind, String message) {
        for (var action : enabled.values()) {
            if (action instanceof Agent.Hosted hosted && kind.isInstance(hosted.tool())) {
                return kind.cast(hosted.tool());
            }
        }
        throw new ModelBehaviorException(message);
    }

    private static ComputerAction firstComputerAction(JsonNode protocol) {
        var batch = protocol.get("actions");
        if (batch != null && batch.isArray() && !batch.isEmpty()) {
            return ComputerAction.fromJson(batch.get(0));
        }
        var single = protocol.get("action");
        if (single != null && !single.isNull()) {
            return ComputerAction.fromJson(single);
        }
        throw new IllegalArgumentException("computer_call items must include action or actions");
    }

    private static boolean isPendingShellStatus(String status) {
        return status != null && !status.isEmpty() && !"completed".equals(status);
    }

    private static ModelItem.FunctionCallItem functionCall(Model.Item item) {
        var protocol = JSON.createObjectNode();
        protocol.put("type", "function_call");
        protocol.put("callId", item.id());
        protocol.put("name", item.name());
        var data = item.data();
        protocol.put("arguments", data == null ? "" : data.isTextual() ? data.asText() : data.toString());
        var decoded = ModelItem.decode(protocol);
        if (decoded instanceof ModelItem.FunctionCallItem call) return call;
        throw new IllegalArgumentException("Expected a function call item");
    }

    private static ModelItem hostedApprovalRaw(JsonNode providerData) {
        var node = providerData.deepCopy();
        ObjectNode raw = (ObjectNode) node;
        raw.put("type", "hosted_tool_call");
        raw.put("name", providerData.path("name").asText("mcp_approval_request"));
        raw.put("id", providerData.path("id").asText());
        raw.put("status", "in_progress");
        raw.set("providerData", providerData.deepCopy());
        return ModelItem.decode(raw);
    }

    private static ModelItem decode(JsonNode protocol) {
        return ModelItem.decode(protocol);
    }

    private static ModelItem decodeQuietly(JsonNode protocol) {
        try {
            return ModelItem.decode(protocol);
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
