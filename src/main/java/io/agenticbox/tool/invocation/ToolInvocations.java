package io.agenticbox.tool.invocation;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.items.RunToolApprovalItem;
import io.agenticbox.run.McpApprovalCall;
import io.agenticbox.run.RunApprovals;
import java.util.Map;
import java.util.Objects;

/**
 * The approval-aware half of {@code toolInvocation.ts}: the thin functions that forward one
 * invocation into the run's approval state.
 *
 * <p>The pure identity helpers live in {@link ToolInvocationFingerprint}. Everything here takes a
 * {@link RunApprovals} — on the JVM side the approval surface that {@code runContext.ts} exposes as
 * {@code _validateToolInvocation}, {@code _registerFunctionCall}, {@code _bindMcpApprovalRequest},
 * {@code _clearMcpApprovalCalls}, {@code isToolApproved}, {@code _getFunctionRejectionMessage} and
 * {@code _getToolInvocationRejectionMessage}.</p>
 *
 * <p>Two JVM forms replace TypeScript object-shaped parameters:</p>
 * <ul>
 *   <li>{@code tool: { name: string }} becomes {@code toolName} plus the optional
 *       {@code functionToolStateKey}, which is exactly what
 *       {@code getCanonicalToolName(tool, toolCall)} computes ({@code getFunctionToolStateKey(tool)
 *       ?? tool.name}).</li>
 *   <li>{@code isMcpToolApprovalRequiredPerCall(tool)} becomes the explicit
 *       {@code approvalRequiredPerCall} flag, because the JVM tool types do not carry an MCP
 *       approval-definition binding.</li>
 * </ul>
 */
public final class ToolInvocations {

    private ToolInvocations() {
    }

    /** The validated canonical identity of a tool invocation. */
    public record ValidatedInvocation(String callId, String fingerprint) {
    }

    /**
     * Validates a tool invocation against its owning agent. Mirrors
     * {@code validateToolInvocationApproval}.
     */
    public static ValidatedInvocation validateToolInvocationApproval(
            RunApprovals context,
            Agent agent,
            String functionToolStateKey,
            String toolName,
            JsonNode toolCall) {
        String canonicalName = canonicalToolName(functionToolStateKey, toolName, toolCall);
        RunApprovals.Invocation invocation =
                context.validateToolInvocation(agent, canonicalName, toolCall);
        return new ValidatedInvocation(invocation.callId(), invocation.fingerprint());
    }

    /** Mirrors {@code validateToolInvocationName}: validation with an already-resolved name. */
    public static ValidatedInvocation validateToolInvocationName(
            RunApprovals context, Agent agent, String toolName, JsonNode toolCall) {
        RunApprovals.Invocation invocation =
                context.validateToolInvocation(agent, toolName, toolCall);
        return new ValidatedInvocation(invocation.callId(), invocation.fingerprint());
    }

    /** Mirrors {@code getHandoffToolInvocationName}: {@code handoff:<name>}. */
    public static String getHandoffToolInvocationName(String handoffName) {
        return "handoff:" + handoffName;
    }

    /** Mirrors {@code validateHandoffToolInvocation}. */
    public static ValidatedInvocation validateHandoffToolInvocation(
            RunApprovals context, Agent agent, String handoffName, JsonNode toolCall) {
        RunApprovals.Invocation invocation = context.validateToolInvocation(
                agent, getHandoffToolInvocationName(handoffName), toolCall);
        return new ValidatedInvocation(invocation.callId(), invocation.fingerprint());
    }

    /**
     * Realtime keeps a trusted copy and hands the application a separate item, so both must carry
     * the same MCP binding. Mirrors {@code bindMcpApprovalRequests}.
     *
     * @return {@code true} when both items were bound, {@code false} when the trusted copy is not a
     *         function call or the agent has no pending call with that ID
     */
    public static boolean bindMcpApprovalRequests(
            RunApprovals context, RunToolApprovalItem trusted, RunToolApprovalItem request) {
        Objects.requireNonNull(trusted, "trusted");
        Objects.requireNonNull(request, "request");
        String type = trusted.rawItem() != null ? trusted.rawItem().type() : null;
        Map<String, McpApprovalCall> calls = context.mcpApprovalCalls(trusted.agent());
        String callId = ToolInvocationFingerprint.getToolInvocationCallId(
                trusted.rawItem() != null ? trusted.rawItem().toJson() : null);
        if (!"function_call".equals(type) || calls == null || callId == null
                || !calls.containsKey(callId)) {
            return false;
        }
        context.bindMcpApprovalRequest(trusted);
        context.bindMcpApprovalRequest(request);
        return true;
    }

    /**
     * Registers a function invocation after duplicate suppression, never when continuing a pending
     * call. Mirrors {@code registerFunctionToolInvocation}.
     *
     * @return the binding token when the tool requires a per-call decision, otherwise {@code null}
     */
    public static String registerFunctionToolInvocation(
            RunApprovals context,
            Agent agent,
            boolean approvalRequiredPerCall,
            String callId) {
        return context.registerFunctionCall(agent, callId, approvalRequiredPerCall);
    }

    /** Mirrors {@code clearMcpApprovalCalls}. */
    public static void clearMcpApprovalCalls(RunApprovals context, Map<String, String> bindings) {
        context.clearMcpApprovalCalls(bindings);
    }

    /**
     * Resolves the approval decision for one invocation. Mirrors
     * {@code getToolInvocationApproval}.
     *
     * @return {@code true} approved, {@code false} rejected, {@code null} undecided
     */
    public static Boolean getToolInvocationApproval(
            RunApprovals context,
            Agent agent,
            String functionToolStateKey,
            String toolName,
            JsonNode toolCall) {
        String canonicalName = canonicalToolName(functionToolStateKey, toolName, toolCall);
        ValidatedInvocation invocation =
                validateToolInvocationName(context, agent, canonicalName, toolCall);
        return context.isToolApproved(canonicalName, invocation.callId(), true, agent);
    }

    /**
     * Resolves the per-call rejection message for one invocation. Mirrors
     * {@code getToolInvocationRejectionMessage}.
     */
    public static String getToolInvocationRejectionMessage(
            RunApprovals context,
            Agent agent,
            String functionToolStateKey,
            String toolName,
            JsonNode toolCall) {
        String canonicalName = canonicalToolName(functionToolStateKey, toolName, toolCall);
        ValidatedInvocation invocation =
                validateToolInvocationName(context, agent, canonicalName, toolCall);
        return context.getFunctionRejectionMessage(canonicalName, invocation.callId(), agent);
    }

    /**
     * Resolves a rejection message from the owning per-call binding or a sticky tool-wide
     * rejection. Mirrors {@code getBoundToolInvocationRejectionMessage}.
     */
    public static String getBoundToolInvocationRejectionMessage(
            RunApprovals context, Agent agent, String toolName, JsonNode toolCall) {
        return context.getToolInvocationRejectionMessage(agent, toolName, toolCall);
    }

    /**
     * Mirrors the private {@code getCanonicalToolName}: a function call is keyed by the function
     * tool's state key with the tool name as fallback; every other call keeps the tool name.
     */
    static String canonicalToolName(String functionToolStateKey, String toolName, JsonNode toolCall) {
        boolean functionCall = typeOf(toolCall) != null && "function_call".equals(typeOf(toolCall));
        if (!functionCall) {
            return toolName;
        }
        return functionToolStateKey != null ? functionToolStateKey : toolName;
    }

    private static String typeOf(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode type = node.get("type");
        return type != null && type.isTextual() ? type.textValue() : null;
    }
}
