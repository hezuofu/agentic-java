package io.agenticbox.tool;

import io.agenticbox.Agent;
import io.agenticbox.items.RunItemBase;
import io.agenticbox.items.RunToolApprovalItem;
import io.agenticbox.items.RunToolCallOutputItem;
import io.agenticbox.types.ModelItem;
import io.agenticbox.utils.SmartString;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Declarative tool-use behaviors and the finalization check, mirroring
 * {@code checkForFinalOutputFromTools} and {@code collectInterruptions} in
 * {@code runner/toolExecution.ts}.
 *
 * <p>The check reproduces the reference's order exactly: clear the terminal producer, stop on an
 * empty batch, surface pending approvals, drop results produced by a {@code program} caller, refuse
 * to finalize on an incomplete function result, then let the behavior decide. Whatever the decision
 * was, the branch that produced a final output records a {@link TerminalProducer} so a later resume
 * can tell which call ended the run.</p>
 *
 * <p><b>Gap:</b> the recorded producer has no consumer yet. The reference feeds it to
 * {@code capturePendingSessionWriteTerminalFinalization} when it creates a pending session write;
 * this port only reconciles and validates pending writes it restored from a checkpoint, so
 * {@code PendingSessionWrite.terminalToolFinalization} is still always empty in a freshly started
 * run. {@link TerminalToolFinalizationCapture} holds the capture step, ready for whoever wires write
 * creation.</p>
 */
public final class ToolUseBehaviors {

    /** {@code 'run_llm_again'}. */
    public static final String RUN_LLM_AGAIN = "run_llm_again";
    /** {@code 'stop_on_first_tool'}. */
    public static final String STOP_ON_FIRST_TOOL = "stop_on_first_tool";
    /** {@code 'stop_at_tool_names'}, the serialized name of the declarative object form. */
    public static final String STOP_AT_TOOL_NAMES = "stop_at_tool_names";
    /** {@code 'function'}, the serialized name of a custom resolver. */
    public static final String FUNCTION = "function";

    private static final ToolUseBehavior RUN_LLM_AGAIN_BEHAVIOR = new RunLlmAgainBehavior();
    private static final ToolUseBehavior STOP_ON_FIRST_TOOL_BEHAVIOR = new StopOnFirstToolBehavior();

    private ToolUseBehaviors() {}

    /**
     * The terminal decision of one tool batch, mirroring the reference's
     * {@code PendingSessionWriteTerminalProducer}. {@code selectedCallId} is only set when the
     * behavior picked one call out of the batch.
     */
    public record TerminalProducer(ToolUseBehavior behavior, List<String> resultCallIds,
                                   List<RunToolCallOutputItem> resultItems,
                                   String selectedCallId, String finalOutput) {
        public TerminalProducer {
            Objects.requireNonNull(behavior, "behavior");
            resultCallIds = resultCallIds == null ? List.of() : List.copyOf(resultCallIds);
            resultItems = resultItems == null ? List.of() : List.copyOf(resultItems);
            finalOutput = finalOutput == null ? "" : finalOutput;
        }
    }

    /**
     * Where a {@link TerminalProducer} is kept. The reference stores it in a {@code WeakMap} keyed
     * by the run state and deletes the entry at the start of every check; a recorder mirrors that
     * with {@link #clear()}.
     */
    public interface TerminalProducerRecorder {
        void record(TerminalProducer producer);

        /** Forgets any previous producer; called before every check. */
        default void clear() {}
    }

    public static ToolUseBehavior runLlmAgain() {
        return RUN_LLM_AGAIN_BEHAVIOR;
    }

    public static ToolUseBehavior stopOnFirstTool() {
        return STOP_ON_FIRST_TOOL_BEHAVIOR;
    }

    /**
     * Stops when one of {@code toolNames} produced output. The first result in the batch whose
     * tool matches wins, and a handoff tool named the same counts, as TypeScript's
     * {@code matchesFunctionToolName} does.
     */
    public static ToolUseBehavior stopAtToolNames(List<String> toolNames) {
        if (toolNames == null || toolNames.isEmpty()) {
            throw new IllegalArgumentException("stopAtToolNames requires at least one name.");
        }
        return new StopAtToolNamesBehavior(toolNames);
    }

    /** Wraps a caller-supplied resolver. */
    public static ToolUseBehavior custom(ToolUseBehavior behavior) {
        return Objects.requireNonNull(behavior, "behavior");
    }

    /** Maps a serialized behavior flag, rejecting anything else. */
    public static ToolUseBehavior fromFlag(String flag) {
        if (RUN_LLM_AGAIN.equals(flag)) return runLlmAgain();
        if (STOP_ON_FIRST_TOOL.equals(flag)) return stopOnFirstTool();
        throw new IllegalArgumentException("Invalid toolUseBehavior: " + flag);
    }

    /**
     * Collects approval items from tool results and any extra run items.
     *
     * <p>A {@code FunctionOutput} contributes its own run item when that item is an approval, plus
     * the interruptions carried from a nested agent run.</p>
     */
    public static List<RunToolApprovalItem> collectInterruptions(
            List<FunctionToolResult> toolResults, List<RunItemBase> additionalItems) {
        List<RunToolApprovalItem> interruptions = new ArrayList<>();
        if (additionalItems != null) {
            for (RunItemBase item : additionalItems) {
                if (item instanceof RunToolApprovalItem approval) interruptions.add(approval);
            }
        }
        if (toolResults != null) {
            for (FunctionToolResult result : toolResults) {
                if (result.runItem() instanceof RunToolApprovalItem approval) {
                    interruptions.add(approval);
                }
                if (result instanceof FunctionToolResult.FunctionOutput output) {
                    interruptions.addAll(output.interruptions());
                }
            }
        }
        return interruptions;
    }

    /** Decides whether the batch ended the run, without recording the decision. */
    public static ToolsToFinalOutputResult checkForFinalOutput(Agent.Context context,
                                                               List<FunctionToolResult> toolResults,
                                                               ToolUseBehavior behavior,
                                                               List<RunItemBase> additionalItems) {
        return checkForFinalOutput(context, toolResults, behavior, additionalItems, null);
    }

    /**
     * Decides whether the batch ended the run and records the decision on {@code recorder}.
     *
     * <p>Order matters and follows the TypeScript checker: an empty batch never finalizes, a
     * pending approval always interrupts, results a {@code program} caller produced cannot end the
     * run, and an incomplete function result keeps the model running. Only then does the behavior
     * get a say, and only its own branch records a producer.</p>
     */
    public static ToolsToFinalOutputResult checkForFinalOutput(Agent.Context context,
                                                               List<FunctionToolResult> toolResults,
                                                               ToolUseBehavior behavior,
                                                               List<RunItemBase> additionalItems,
                                                               TerminalProducerRecorder recorder) {
        if (recorder != null) recorder.clear();
        List<FunctionToolResult> results = toolResults == null ? List.of() : toolResults;
        boolean hasAdditional = additionalItems != null && !additionalItems.isEmpty();
        if (results.isEmpty() && !hasAdditional) {
            return ToolsToFinalOutputResult.NotFinal.INSTANCE;
        }
        List<RunToolApprovalItem> interruptions = collectInterruptions(results, additionalItems);
        if (!interruptions.isEmpty()) {
            return new ToolsToFinalOutputResult.Interrupted(interruptions);
        }

        // A program-owned result is the model's own code calling a tool; it can never be the run's
        // final answer, so it is dropped before the behavior even sees the batch.
        List<FunctionToolResult> finalization = new ArrayList<>(results.size());
        boolean incomplete = false;
        for (FunctionToolResult result : results) {
            if (isProgramOwned(result)) continue;
            finalization.add(result);
            if (isIncompleteFunctionResult(result)) incomplete = true;
        }
        if (finalization.isEmpty() || incomplete) {
            return ToolsToFinalOutputResult.NotFinal.INSTANCE;
        }

        Objects.requireNonNull(behavior, "behavior");
        String kind = behavior.kind();
        if (RUN_LLM_AGAIN.equals(kind)) {
            return ToolsToFinalOutputResult.NotFinal.INSTANCE;
        }

        FunctionToolResult first = finalization.get(0);
        if (STOP_ON_FIRST_TOOL.equals(kind)) {
            if (!(first instanceof FunctionToolResult.FunctionOutput output)) {
                return ToolsToFinalOutputResult.NotFinal.INSTANCE;
            }
            String text = smartString(output.output());
            String callId = output.runItem().callId();
            List<FunctionToolResult.FunctionOutput> outputs = new ArrayList<>();
            List<String> resultCallIds = new ArrayList<>();
            for (FunctionToolResult result : finalization) {
                if (result instanceof FunctionToolResult.FunctionOutput functionOutput) {
                    outputs.add(functionOutput);
                    String id = functionOutput.runItem().callId();
                    if (id != null) resultCallIds.add(id);
                }
            }
            // Only a batch whose every member is an identified function output can be replayed.
            if (callId != null && resultCallIds.size() == finalization.size()) {
                record(recorder, new TerminalProducer(behavior, resultCallIds,
                        outputs.stream().map(FunctionToolResult.FunctionOutput::runItem).toList(),
                        callId, text));
            }
            return new ToolsToFinalOutputResult.Final(text);
        }

        if (STOP_AT_TOOL_NAMES.equals(kind)) {
            List<String> names = behavior.stoppingToolNames() == null
                    ? List.of() : behavior.stoppingToolNames();
            FunctionToolResult.FunctionOutput stopping = null;
            for (FunctionToolResult result : finalization) {
                if (result instanceof FunctionToolResult.FunctionOutput output
                        && names.contains(output.tool().spec().name())) {
                    stopping = output;
                    break;
                }
            }
            if (stopping == null) {
                return ToolsToFinalOutputResult.NotFinal.INSTANCE;
            }
            String text = smartString(stopping.output());
            String callId = stopping.runItem().callId();
            if (callId != null) {
                record(recorder, new TerminalProducer(behavior, List.of(callId),
                        List.of(stopping.runItem()), callId, text));
            }
            return new ToolsToFinalOutputResult.Final(text);
        }

        ToolsToFinalOutputResult outcome = behavior.check(context, finalization);
        if (outcome != null && outcome.isFinalOutput()) {
            List<String> resultCallIds = new ArrayList<>();
            List<RunToolCallOutputItem> resultItems = new ArrayList<>();
            for (FunctionToolResult result : finalization) {
                if (result instanceof FunctionToolResult.FunctionOutput output
                        && output.runItem().callId() != null) {
                    resultCallIds.add(output.runItem().callId());
                    resultItems.add(output.runItem());
                }
            }
            if (resultCallIds.size() == finalization.size()) {
                record(recorder, new TerminalProducer(behavior, resultCallIds, resultItems,
                        null, outputText(outcome)));
            }
        }
        return outcome;
    }

    private static void record(TerminalProducerRecorder recorder, TerminalProducer producer) {
        if (recorder != null) recorder.record(producer);
    }

    private static String outputText(ToolsToFinalOutputResult result) {
        return result instanceof ToolsToFinalOutputResult.Final finalResult
                ? finalResult.output() : "";
    }

    /**
     * Whether the result came from a {@code program} caller. Read from the raw item's JSON because
     * the caller union lives there and every result variant can carry it.
     */
    private static boolean isProgramOwned(FunctionToolResult result) {
        JsonNode caller = rawItem(result) == null ? null : rawItem(result).toJson().get("caller");
        return caller != null && caller.isObject()
                && caller.get("type") != null && "program".equals(caller.get("type").asText());
    }

    /** Whether this is a {@code function_output} whose raw result is still {@code incomplete}. */
    private static boolean isIncompleteFunctionResult(FunctionToolResult result) {
        if (!(result instanceof FunctionToolResult.FunctionOutput)) return false;
        ModelItem raw = rawItem(result);
        if (!(raw instanceof ModelItem.FunctionCallResultItem functionResult)) return false;
        return ModelItem.STATUS_INCOMPLETE.equals(functionResult.status());
    }

    private static ModelItem rawItem(FunctionToolResult result) {
        return result.runItem() == null ? null : result.runItem().rawItem();
    }

    private static String smartString(JsonNode output) {
        if (output == null || output.isNull()) return "";
        if (output.isTextual()) return output.textValue();
        return SmartString.toSmartString(output);
    }

    /** {@code 'run_llm_again'}: the model always runs again. */
    private record RunLlmAgainBehavior() implements ToolUseBehavior {
        @Override
        public String kind() {
            return RUN_LLM_AGAIN;
        }

        @Override
        public ToolsToFinalOutputResult check(Agent.Context context,
                                              List<FunctionToolResult> toolResults) {
            return ToolsToFinalOutputResult.NotFinal.INSTANCE;
        }
    }

    /** {@code 'stop_on_first_tool'}: the first function output ends the run. */
    private record StopOnFirstToolBehavior() implements ToolUseBehavior {
        @Override
        public String kind() {
            return STOP_ON_FIRST_TOOL;
        }

        @Override
        public ToolsToFinalOutputResult check(Agent.Context context,
                                              List<FunctionToolResult> toolResults) {
            for (FunctionToolResult result : toolResults) {
                if (result instanceof FunctionToolResult.FunctionOutput output) {
                    return new ToolsToFinalOutputResult.Final(smartString(output.output()));
                }
            }
            return ToolsToFinalOutputResult.NotFinal.INSTANCE;
        }
    }

    /** {@code { stopAtToolNames }}: the first result of a listed tool ends the run. */
    private record StopAtToolNamesBehavior(List<String> names) implements ToolUseBehavior {
        StopAtToolNamesBehavior {
            names = List.copyOf(names);
        }

        @Override
        public String kind() {
            return STOP_AT_TOOL_NAMES;
        }

        @Override
        public List<String> stoppingToolNames() {
            return names;
        }

        @Override
        public ToolsToFinalOutputResult check(Agent.Context context,
                                              List<FunctionToolResult> toolResults) {
            for (FunctionToolResult result : toolResults) {
                if (result instanceof FunctionToolResult.FunctionOutput output
                        && names.contains(output.tool().spec().name())) {
                    return new ToolsToFinalOutputResult.Final(smartString(output.output()));
                }
            }
            return ToolsToFinalOutputResult.NotFinal.INSTANCE;
        }
    }
}
