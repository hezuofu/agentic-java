package io.agenticbox.tool;

import io.agenticbox.Agent;
import io.agenticbox.items.RunToolApprovalItem;
import io.agenticbox.items.RunToolCallOutputItem;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Objects;

/**
 * Outcome of one function-tool invocation, mirroring the {@code FunctionToolResult} union in
 * {@code tool.ts}.
 *
 * <p>Consumed by a caller that drives approvals itself, such as a {@code toolUseBehavior}
 * replacement. The three variants distinguish "the tool ran" from "the tool needs a decision"
 * from "a hosted MCP tool needs a decision" — the last one because a hosted MCP call is approved
 * by a different mechanism than a local function call.</p>
 *
 * <p>The {@code function_output} variant also carries {@code agentRunResult} for nested agent
 * tools; Java types it as {@link io.agenticbox.Runner.Result} (the completed/paused run result),
 * which is the JVM counterpart of the TypeScript {@code RunResult}.</p>
 */
public sealed interface FunctionToolResult
        permits FunctionToolResult.FunctionOutput,
                FunctionToolResult.FunctionApproval,
                FunctionToolResult.HostedMcpToolApproval {

    /** Discriminator, matching the TypeScript {@code type} field. */
    String type();

    /** The tool that was called. */
    Agent.Tool tool();

    /** The run item describing the call. */
    io.agenticbox.items.RunItemBase runItem();

    /** The tool produced output. */
    record FunctionOutput(Agent.Tool tool, JsonNode output, RunToolCallOutputItem runItem,
                          List<RunToolApprovalItem> interruptions,
                          io.agenticbox.Runner.Result agentRunResult) implements FunctionToolResult {

        public static final String TYPE = "function_output";

        public FunctionOutput {
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(output, "output");
            Objects.requireNonNull(runItem, "runItem");
            interruptions = interruptions == null ? List.of() : List.copyOf(interruptions);
        }

        /** The nested run is not reported, as with an omitted {@code agentRunResult}. */
        public FunctionOutput(Agent.Tool tool, JsonNode output, RunToolCallOutputItem runItem,
                              List<RunToolApprovalItem> interruptions) {
            this(tool, output, runItem, interruptions, null);
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    /** The tool requires approval before it can run. */
    record FunctionApproval(Agent.Tool tool, RunToolApprovalItem runItem)
            implements FunctionToolResult {

        public static final String TYPE = "function_approval";

        public FunctionApproval {
            Objects.requireNonNull(tool, "tool");
            Objects.requireNonNull(runItem, "runItem");
        }

        @Override
        public String type() {
            return TYPE;
        }
    }

    /**
     * A hosted MCP tool requires approval. Java models hosted MCP tools as provider data rather
     * than as tool objects, so the server label stands in for the TypeScript tool reference.
     */
    record HostedMcpToolApproval(String serverLabel, RunToolApprovalItem runItem)
            implements FunctionToolResult {

        public static final String TYPE = "hosted_mcp_tool_approval";

        public HostedMcpToolApproval {
            Objects.requireNonNull(serverLabel, "serverLabel");
            Objects.requireNonNull(runItem, "runItem");
        }

        @Override
        public String type() {
            return TYPE;
        }

        /** The approval always belongs to the run item's own agent. */
        @Override
        public Agent.Tool tool() {
            return null;
        }
    }
}
