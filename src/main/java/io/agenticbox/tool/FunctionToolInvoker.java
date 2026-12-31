package io.agenticbox.tool;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Schemas;
import io.agenticbox.error.ToolTimeoutException;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.concurrent.CancellationException;

/**
 * Direct invocation of one {@link Agent.Tool}, mirroring {@code invokeFunctionTool} and
 * {@code validateFunctionToolOutput} from {@code tool.ts}.
 *
 * <p>The run loop already performs these steps inline; this class exposes the same steps so a
 * caller can invoke a tool outside a run (an interactive approval flow, a targeted retry, a
 * test harness) and still get the declared deadline, the declared timeout behaviour, the timeout
 * recovery function and output-schema validation.</p>
 *
 * <p>Approval policies, input guardrails and output guardrails are <b>not</b> applied here: in
 * TypeScript they belong to the run loop around {@code invokeFunctionTool}, not to the invocation
 * itself, and applying them twice would be worse than not applying them.</p>
 */
public final class FunctionToolInvoker {

    private FunctionToolInvoker() {}

    /**
     * Invokes the tool under its configured deadline.
     *
     * @return the tool output
     * @throws ToolTimeoutException when the deadline expires and the tool raises on timeout
     * @throws CancellationException when the surrounding run was cancelled
     */
    public static JsonNode invoke(FunctionToolInvocation invocation) throws Exception {
        var tool = invocation.tool();
        var context = invocation.runContext();
        var input = invocation.input();
        context.cancellation().check();
        try {
            var details = invocation.details();
            var output = Model.copy(ToolTimeouts.call(
                    tool.spec().name(),
                    tool.options().timeoutMs(),
                    () -> tool.handler() instanceof Agent.DetailedHandler detailed
                            ? detailed.runWithDetails(context, input,
                                    details == null ? ToolCallDetails.NONE : details)
                            : tool.handler().run(context, input),
                    () -> context.cancellation().isCancelled()));
            context.cancellation().check();
            return output;
        } catch (ToolTimeoutException timeout) {
            if (timeoutBehavior(tool) == Agent.ToolTimeoutBehavior.RAISE_EXCEPTION) throw timeout;
            var recovery = tool.options().timeoutErrorFunction();
            if (recovery == null) {
                return Agent.json("Tool '" + tool.spec().name() + "' timed out after "
                        + tool.options().timeoutMs() + "ms.");
            }
            var replaced = Model.copy(recovery.recover(context, timeout));
            context.cancellation().check();
            return replaced;
        }
    }

    /**
     * Validates {@code output} against the tool's output schema. An unstructured tool passes the
     * value through unchanged.
     */
    public static JsonNode validateOutput(Agent.Tool tool, JsonNode output,
                                          Agent.Context runContext) {
        if (tool.outputSchema() == null || tool.outputSchema().isNull()) return output;
        Schemas.validate(tool.outputSchema(), output, "Invalid tool output");
        return output;
    }

    /**
     * The effective timeout behaviour: an explicit setting wins, otherwise a tool with an output
     * schema raises and an unstructured tool returns the message as its result.
     */
    public static Agent.ToolTimeoutBehavior timeoutBehavior(Agent.Tool tool) {
        if (tool.options().timeoutBehavior() != null) return tool.options().timeoutBehavior();
        return tool.outputSchema() == null || tool.outputSchema().isNull()
                ? Agent.ToolTimeoutBehavior.ERROR_AS_RESULT
                : Agent.ToolTimeoutBehavior.RAISE_EXCEPTION;
    }
}
