package io.agenticbox.tool;

import io.agenticbox.Agent;
import io.agenticbox.items.RunToolApprovalItem;
import java.util.List;

/**
 * Decides what happens after a batch of tool results, mirroring {@code ToolUseBehavior} in
 * {@code agent.ts}.
 *
 * <p>TypeScript models this as {@code 'run_llm_again' | 'stop_on_first_tool' |
 * { stopAtToolNames } | ToolToFinalOutputFunction}. Java cannot put a string, a record and a
 * lambda in one type without a wrapper, so the three declarative forms are factory methods on
 * {@link ToolUseBehaviors} that return this interface, and {@link #check} is the whole contract
 * the run loop needs.</p>
 */
@FunctionalInterface
public interface ToolUseBehavior {

    /** Evaluates the results of one tool batch. */
    ToolsToFinalOutputResult check(Agent.Context context, List<FunctionToolResult> toolResults);

    /**
     * Which declarative form this behavior is. TypeScript's {@code ToolUseBehavior} is a
     * discriminated union, so the run loop can tell the three declarative shapes apart from a custom
     * function; Java collapses them into one interface, so the kind travels as data. Values match
     * {@link ToolUseBehaviors#RUN_LLM_AGAIN}, {@link ToolUseBehaviors#STOP_ON_FIRST_TOOL},
     * {@code "stop_at_tool_names"} and {@code "function"}.
     */
    default String kind() {
        return "function";
    }

    /** The stopping names of a {@code stop_at_tool_names} behavior, or {@code null} otherwise. */
    default List<String> stoppingToolNames() {
        return null;
    }

    /** The default: the model sees the tool results and runs again. */
    static ToolUseBehavior runLlmAgain() {
        return ToolUseBehaviors.runLlmAgain();
    }

    /** Stops after the first tool call and uses its output as the final answer. */
    static ToolUseBehavior stopOnFirstTool() {
        return ToolUseBehaviors.stopOnFirstTool();
    }

    /** Stops only when one of {@code toolNames} was called. */
    static ToolUseBehavior stopAtToolNames(String... toolNames) {
        return ToolUseBehaviors.stopAtToolNames(List.of(toolNames));
    }
}
