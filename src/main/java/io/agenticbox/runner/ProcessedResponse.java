package io.agenticbox.runner;

import io.agenticbox.Agent;
import io.agenticbox.items.RunToolApprovalItem;
import io.agenticbox.tools.hosted.ApplyPatchTool;
import io.agenticbox.tools.hosted.ComputerAction;
import io.agenticbox.tools.hosted.ComputerTool;
import io.agenticbox.tools.hosted.ShellAction;
import io.agenticbox.tools.hosted.ShellTool;
import io.agenticbox.types.ModelItem;
import io.agenticbox.types.ProviderData;
import java.util.List;
import java.util.Objects;

/**
 * The batch of tool work produced by one model response, mirroring
 * {@code ProcessedResponse} in src/runner/types.ts.
 *
 * <p>Carries the same nine execution/bookkeeping lists the reference builds, including
 * {@code handoffs}, {@code functionToolsNotFound} and {@code mcpApprovalRequests}, plus the two
 * derived flags the reference closes over ({@code hasHostedShellCall} and
 * {@code hasGeneratedClientToolSearchOutputs}); {@link #hasToolsOrApprovalsToRun()} follows the
 * reference predicate term by term.
 */
public record ProcessedResponse(
        List<ModelItem> newItems,
        List<HandoffRun> handoffs,
        List<FunctionRun> functions,
        List<FunctionNotFound> functionToolsNotFound,
        List<ComputerRun> computerActions,
        List<ShellRun> shellActions,
        List<ApplyPatchRun> applyPatchActions,
        List<MCPApprovalRequest> mcpApprovalRequests,
        List<String> toolsUsed,
        boolean hasHostedShellCall,
        boolean hasGeneratedClientToolSearchOutputs) {

    public ProcessedResponse {
        newItems = newItems == null ? List.of() : List.copyOf(newItems);
        handoffs = handoffs == null ? List.of() : List.copyOf(handoffs);
        functions = functions == null ? List.of() : List.copyOf(functions);
        functionToolsNotFound =
                functionToolsNotFound == null ? List.of() : List.copyOf(functionToolsNotFound);
        computerActions = computerActions == null ? List.of() : List.copyOf(computerActions);
        shellActions = shellActions == null ? List.of() : List.copyOf(shellActions);
        applyPatchActions = applyPatchActions == null ? List.of() : List.copyOf(applyPatchActions);
        mcpApprovalRequests =
                mcpApprovalRequests == null ? List.of() : List.copyOf(mcpApprovalRequests);
        toolsUsed = toolsUsed == null ? List.of() : List.copyOf(toolsUsed);
    }

    /**
     * The six-list shape callers used before the remaining TypeScript fields were modeled: no
     * handoffs, no unresolved functions, no MCP approval requests, neither derived flag set.
     */
    public ProcessedResponse(List<ModelItem> newItems, List<FunctionRun> functions,
                             List<ComputerRun> computerActions, List<ShellRun> shellActions,
                             List<ApplyPatchRun> applyPatchActions, List<String> toolsUsed) {
        this(newItems, List.of(), functions, List.of(), computerActions, shellActions,
                applyPatchActions, List.of(), toolsUsed, false, false);
    }

    /** One resolved handoff call. Mirrors {@code ToolRunHandoff}. */
    public record HandoffRun(ModelItem.FunctionCallItem toolCall, Agent.Handoff handoff) {
        public HandoffRun {
            Objects.requireNonNull(toolCall, "toolCall");
            Objects.requireNonNull(handoff, "handoff");
        }
    }

    /** One resolved function-tool call. Mirrors {@code ToolRunFunction}. */
    public record FunctionRun(ModelItem.FunctionCallItem toolCall, Agent.Tool tool) {
        public FunctionRun {
            Objects.requireNonNull(toolCall, "toolCall");
        }
    }

    /**
     * A function call that matched no configured tool. Mirrors {@code ToolRunFunctionNotFound};
     * {@code reason} is {@code "not_loaded"} when the tool is only unavailable because it has not
     * been loaded yet, otherwise {@code null}.
     */
    public record FunctionNotFound(ModelItem.FunctionCallItem toolCall, String toolName,
                                   String reason) {
        public FunctionNotFound {
            Objects.requireNonNull(toolCall, "toolCall");
        }
    }

    /** One resolved computer action. Mirrors {@code ToolRunComputer}; {@code toolCall} is the source item. */
    public record ComputerRun(ComputerAction action, ComputerTool computer, ModelItem toolCall) {
        public ComputerRun {
            Objects.requireNonNull(action, "action");
        }

        public ComputerRun(ComputerAction action, ComputerTool computer) {
            this(action, computer, null);
        }
    }

    /** One resolved shell action. Mirrors {@code ToolRunShell}; {@code toolCall} is the source item. */
    public record ShellRun(ShellAction action, ShellTool shell, ModelItem toolCall) {
        public ShellRun {
            Objects.requireNonNull(action, "action");
        }

        public ShellRun(ShellAction action, ShellTool shell) {
            this(action, shell, null);
        }
    }

    /** One resolved apply-patch action. Mirrors {@code ToolRunApplyPatch}; {@code toolCall} is the source item. */
    public record ApplyPatchRun(io.agenticbox.tools.hosted.ApplyPatchOperation operation,
                                ApplyPatchTool applyPatch, ModelItem toolCall) {
        public ApplyPatchRun {
            Objects.requireNonNull(operation, "operation");
        }

        public ApplyPatchRun(io.agenticbox.tools.hosted.ApplyPatchOperation operation,
                             ApplyPatchTool applyPatch) {
            this(operation, applyPatch, null);
        }
    }

    /** A hosted MCP call awaiting approval. Mirrors {@code ToolRunMCPApprovalRequest}. */
    public record MCPApprovalRequest(RunToolApprovalItem requestItem,
                                     ProviderData.HostedMCPTool mcpTool) {
        public MCPApprovalRequest {
            Objects.requireNonNull(requestItem, "requestItem");
            Objects.requireNonNull(mcpTool, "mcpTool");
        }
    }

    /** Mirrors {@code ProcessedResponse.hasToolsOrApprovalsToRun()}, term by term. */
    public boolean hasToolsOrApprovalsToRun() {
        return !handoffs.isEmpty()
                || !functions.isEmpty()
                || !functionToolsNotFound.isEmpty()
                || !mcpApprovalRequests.isEmpty()
                || !computerActions.isEmpty()
                || !shellActions.isEmpty()
                || hasHostedShellCall
                || !applyPatchActions.isEmpty()
                || hasGeneratedClientToolSearchOutputs;
    }
}
