package io.agenticbox.runner;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import io.agenticbox.state.RunState;

/**
 * The resume-time half of the blocked-output contract, mirroring
 * {@code shouldDeferInterruptedSessionItems} and {@code assertResumedSessionOutputGuardrailSafety}
 * from {@code runner/blockedOutputPersistence.ts}.
 *
 * <p>An output-bearing approval checkpoint parked while output guardrails were enabled owes the
 * session nothing yet: a resume may only write the calls it can still prove ownership of. The checks
 * here refuse a checkpoint whose provenance cannot be shown, and give back a state whose turn
 * persistence starts over when there is no session to bind it to.</p>
 *
 * <p>The reference proves ownership through its {@code RunItem} provenance classes. This port keeps
 * generated items as plain protocol payloads, so the same proof is read off the item types and the
 * call ids the checkpoint recorded; the guards that need per-item provenance (missing response
 * output, non-function response item, unproven generated-item range, missing guardrail-result
 * boundary) are reported as one refusal instead of four separate reasons.</p>
 */
public final class BlockedResumeSafety {
    /** Mirrors the reference's terminal-output provenance refusal. */
    public static final String TERMINAL_OUTPUT_PROVENANCE_ERROR =
            "Cannot resume this serialized terminal output because terminal tool output provenance "
                    + "could not be verified after the tool behavior changed. Continue the live "
                    + "RunState or start a new run from safe input.";

    /** Mirrors the reference's unproven-ownership refusal for output-bearing checkpoints. */
    public static final String OUTPUT_BEARING_APPROVAL_ERROR =
            "Cannot resume an output-bearing approval checkpoint with a Session while output "
                    + "guardrails are enabled because the persisted response ownership cannot be "
                    + "proven. Start a new run from safe input.";

    /** The prefix of the reference's serialized-provenance refusal; the reasons follow in parentheses. */
    public static final String SERIALIZED_PROVENANCE_PREFIX =
            "Cannot resume this serialized output-bearing approval checkpoint because "
                    + "current-response provenance was not preserved (";

    /** The suffix of that refusal, so a caller can rebuild the whole sentence with its reasons. */
    public static final String SERIALIZED_PROVENANCE_SUFFIX = "). Start a new run from safe input.";

    /** One reason from the reference's list: the checkpoint lost the response it was parked on. */
    public static final String REASON_MISSING_RESPONSE_OUTPUT = "missing response output";
    /** One reason: the response it kept is not made only of function calls. */
    public static final String REASON_NON_FUNCTION_RESPONSE_ITEM = "non-function response item";
    /** One reason: the response's own item range cannot be located in the checkpoint. */
    public static final String REASON_UNPROVEN_GENERATED_ITEM_RANGE = "unproven generated-item range";
    /** One reason: nothing marks where this response's tool-output guardrail results start. */
    public static final String REASON_MISSING_GUARDRAIL_RESULT_BOUNDARY =
            "missing guardrail-result boundary";

    private BlockedResumeSafety() {
    }

    /**
     * Mirrors {@code hasOutputBearingApprovalCheckpoint}: a checkpoint is output-bearing once an
     * approval was answered and the turn already turned that answer into a tool output.
     */
    public static boolean hasOutputBearingApprovalCheckpoint(RunState state) {
        if (state.approvals() == null || state.approvals().isEmpty()) return false;
        return state.newItems().stream().anyMatch(item -> item.kind() == Model.Kind.TOOL_RESULT);
    }

    /**
     * Mirrors {@code shouldDeferInterruptedSessionItems}: an interruption parked with output
     * guardrails enabled, under a tool behavior that keeps the output, may not persist its items
     * before a resume proves they belong to the checkpointed response.
     */
    public static boolean shouldDeferInterruptedSessionItems(RunState state,
                                                             boolean hasOutputGuardrail,
                                                             boolean runsLlmAgain) {
        return RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION.equals(state.stepType())
                && hasOutputGuardrail
                && !runsLlmAgain
                && hasOutputBearingApprovalCheckpoint(state);
    }

    /**
     * Mirrors {@code assertResumedSessionOutputGuardrailSafety}.
     *
     * @param boundSessionId the session this resume binds to, or {@code null} when it resumes free
     * @return the state to continue with: without a session, a deferred interruption gives up the
     *         persistence its checkpoint claimed so the turn starts its write from scratch
     * @throws UserError when the checkpoint's provenance cannot be proven
     */
    public static RunState assertResumedSessionOutputGuardrailSafety(RunState state,
                                                                     boolean hasOutputGuardrail,
                                                                     boolean runsLlmAgain,
                                                                     String boundSessionId) {
        if (hasOutputGuardrail
                && RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT.equals(state.stepType())
                && !hasTerminalToolOutputSource(state)
                && completedToolRuns(state) > 0) {
            throw new UserError(TERMINAL_OUTPUT_PROVENANCE_ERROR);
        }
        boolean defer = shouldDeferInterruptedSessionItems(state, hasOutputGuardrail, runsLlmAgain);
        if (boundSessionId == null) {
            if (defer && state.persistedItemCountOrZero() > 0) {
                // Nothing can acknowledge these items, so the resumed turn must not believe they
                // already reached a session.
                return state.withPersistedItemCount(0);
            }
            return state;
        }
        if (!defer || state.persistedItemCountOrZero() <= 0) return state;
        assertPersistedResponseOwnership(state);
        return state;
    }

    /**
     * Mirrors the serialized-provenance half of {@code assertResumedSessionOutputGuardrailSafety}:
     * a checkpoint that came back from storage owes the response it parked on, so a deferring
     * interruption may only resume when that response is still recognisable. The reference reports
     * every missing piece at once; this port recomputes the same list from the checkpointed items.
     *
     * @throws UserError naming the reasons the provenance could not be preserved
     */
    public static void assertSerializedProvenance(RunState state, boolean hasOutputGuardrail,
                                                 boolean runsLlmAgain) {
        if (!shouldDeferInterruptedSessionItems(state, hasOutputGuardrail, runsLlmAgain)) return;
        var reasons = serializedProvenanceReasons(state);
        if (!reasons.isEmpty()) {
            throw new UserError(SERIALIZED_PROVENANCE_PREFIX
                    + String.join(", ", reasons) + SERIALIZED_PROVENANCE_SUFFIX);
        }
    }

    /**
     * The reasons a serialized deferring checkpoint cannot prove the response it parked on, in the
     * reference's order. Empty means the provenance survived the round trip.
     */
    public static java.util.List<String> serializedProvenanceReasons(RunState state) {
        var reasons = new java.util.ArrayList<String>();
        var items = state.newItems();
        var callIds = state.callIds() == null
                ? java.util.Set.<String>of() : java.util.Set.copyOf(state.callIds());
        // The response's own items sit after the turn's input: the reference reads them off the
        // generated items it recorded for the current response.
        java.util.List<Model.Item> responseOutput = new java.util.ArrayList<>();
        for (var item : items) {
            if (!isGenerated(item) || item.kind() == Model.Kind.TOOL_RESULT) continue;
            responseOutput.add(item);
        }
        if (responseOutput.isEmpty()) reasons.add(REASON_MISSING_RESPONSE_OUTPUT);
        if (responseOutput.stream().anyMatch(item -> !isFunctionCall(item))) {
            reasons.add(REASON_NON_FUNCTION_RESPONSE_ITEM);
        }
        if (responseOutput.stream().noneMatch(item -> isFunctionCallOf(item, callIds))) {
            reasons.add(REASON_UNPROVEN_GENERATED_ITEM_RANGE);
        }
        if (!marksGuardrailResultBoundary(state, callIds)) {
            reasons.add(REASON_MISSING_GUARDRAIL_RESULT_BOUNDARY);
        }
        return reasons;
    }

    /**
     * The reference locates the boundary of this response's tool-output guardrail results inside its
     * generated items. This port keeps those results in their own slot, so the boundary is known
     * exactly when the checkpoint recorded a guardrail result for a call of this response, or an
     * executed output that such a result would have annotated.
     */
    private static boolean marksGuardrailResultBoundary(RunState state, java.util.Set<String> callIds) {
        if (state.toolOutputGuardrailResults() != null && !state.toolOutputGuardrailResults().isEmpty()) {
            return true;
        }
        for (var item : state.newItems()) {
            if (item.kind() != Model.Kind.TOOL_RESULT) continue;
            if (callIds.contains(item.id()) && isExecuted(item)) return true;
        }
        return false;
    }

    private static boolean isExecuted(Model.Item item) {
        var protocol = ItemBridge.protocolJson(item);
        String status = protocol.path("status").isTextual() ? protocol.path("status").textValue() : null;
        return "executed".equals(status) || "completed".equals(status);
    }

    /**
     * Mirrors {@code hasTerminalToolOutputSource}: the checkpoint knows its final output came from a
     * tool result only when it recorded the terminal finalization that produced it.
     */
    public static boolean hasTerminalToolOutputSource(RunState state) {
        return state.pendingSessionWrite() != null
                && state.pendingSessionWrite().terminalToolFinalization() != null;
    }

    /** Mirrors {@code currentCompletedToolRuns}: how many tool results of this turn already ran. */
    public static int completedToolRuns(RunState state) {
        int runs = 0;
        for (var item : state.newItems()) {
            if (item.kind() != Model.Kind.TOOL_RESULT) continue;
            var protocol = ItemBridge.protocolJson(item);
            if (!"function_call_result".equals(protocol.path("type").asText())) continue;
            String status = protocol.path("status").isTextual()
                    ? protocol.path("status").textValue() : null;
            if ("executed".equals(status) || "completed".equals(status)) runs++;
        }
        if (runs == 0 && state.completedToolInvocations() != null) {
            // A checkpoint from a run that fingerprinted its completions proves them even when the
            // item payloads were normalised on the way in.
            runs = state.completedToolInvocations().size();
        }
        return runs;
    }

    /**
     * Mirrors the ownership proof {@code assertResumedSessionOutputGuardrailSafety} makes with a
     * session: the only items already persisted must be the function calls of this response, and
     * the first tool output must be the very first item still owed to the session.
     */
    private static void assertPersistedResponseOwnership(RunState state) {
        var items = state.newItems();
        var callIds = state.callIds() == null ? java.util.Set.<String>of() : java.util.Set.copyOf(state.callIds());
        // The reference reads this range off its generated items, which never include the turn's
        // input; this port's item list carries that input in front, so the proof starts where the
        // first generated item sits.
        int generatedStart = 0;
        while (generatedStart < items.size() && !isGenerated(items.get(generatedStart))) {
            generatedStart++;
        }
        int currentStart = -1;
        for (int index = generatedStart; index < items.size(); index++) {
            if (isFunctionCallOf(items.get(index), callIds)) {
                currentStart = index;
                break;
            }
        }
        if (currentStart < 0) throw new UserError(OUTPUT_BEARING_APPROVAL_ERROR);
        int firstOutputIndex = -1;
        for (int index = currentStart; index < items.size(); index++) {
            if (isToolCallOutput(items.get(index))) {
                firstOutputIndex = index;
                break;
            }
        }
        int persisted = state.persistedItemCountOrZero();
        if (firstOutputIndex != persisted) throw new UserError(OUTPUT_BEARING_APPROVAL_ERROR);
        for (int index = currentStart; index < firstOutputIndex; index++) {
            if (!isFunctionCallOf(items.get(index), callIds)) {
                throw new UserError(OUTPUT_BEARING_APPROVAL_ERROR);
            }
        }
    }

    /** Whether an item was produced by the turn rather than handed to it as input. */
    private static boolean isGenerated(Model.Item item) {
        return switch (item.kind()) {
            case TOOL_CALL, TOOL_RESULT, ASSISTANT -> true;
            default -> false;
        };
    }

    private static boolean isFunctionCallOf(Model.Item item, java.util.Set<String> callIds) {
        if (!isFunctionCall(item)) return false;
        var callId = ItemBridge.protocolJson(item).path("callId");
        return callId.isTextual() && callIds.contains(callId.textValue());
    }

    private static boolean isFunctionCall(Model.Item item) {
        return "function_call".equals(ItemBridge.protocolJson(item).path("type").asText());
    }

    private static boolean isToolCallOutput(Model.Item item) {
        if (item.kind() == Model.Kind.TOOL_RESULT) return true;
        var protocol = ItemBridge.protocolJson(item);
        return "function_call_result".equals(protocol.path("type").asText());
    }
}
