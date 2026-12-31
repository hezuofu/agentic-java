package io.agenticbox.runner;

import io.agenticbox.error.UserError;
import io.agenticbox.state.RunState;

/**
 * The accepted-response checkpoint family, mirroring {@code isAcceptedResponseCheckpoint},
 * {@code assertAcceptedResponseServerOwnership}, {@code assertAcceptedResponseContinuationAuthority},
 * {@code markAcceptedResponseProcessingStarted} and {@code markAcceptedResponseFinalizationStarted}
 * from {@code runner/runLoop.ts}.
 *
 * <p>A checkpoint taken after the provider accepted a model response but before the local work of
 * that response finished can only be replayed against the one server-side conversation that owns it.
 * These guards refuse a checkpoint whose owner is ambiguous or different, and refuse to finalize the
 * same accepted response twice.</p>
 *
 * <p>The reference keeps the accepted flag on the parked step ({@code data.responseAccepted}) and
 * the final-output step ({@code responseAccepted}); this port carries both as one
 * {@code acceptedResponse} flag on the run state, which is what {@link RunState} persists.</p>
 */
public final class AcceptedResponseCheckpoint {
    /** Mirrors the reference's ambiguous-owner refusal. */
    public static final String OWNER_ERROR =
            "Accepted model response state requires exactly one server-managed conversation owner";

    /** Mirrors the reference's changed-owner refusal on resume. */
    public static final String CONTINUATION_OWNER_ERROR =
            "Accepted model response state cannot change its server-managed conversation owner";

    /** Mirrors the reference's unfinished-finalization refusal. */
    public static final String UNFINISHED_FINALIZATION_ERROR =
            "An accepted model response has unfinished local finalization and cannot be resumed "
                    + "safely; start a new run instead";

    private AcceptedResponseCheckpoint() {
    }

    /**
     * Mirrors {@code isAcceptedResponseCheckpoint}: an interruption whose response the provider
     * already accepted. Reading it also proves the checkpoint has a single server-side owner.
     */
    public static boolean isAcceptedResponseCheckpoint(RunState state) {
        boolean checkpoint = RunState.STEP_TYPE_NEXT_STEP_INTERRUPTION.equals(state.stepType())
                && Boolean.TRUE.equals(state.acceptedResponse());
        if (checkpoint) assertServerOwnership(state);
        return checkpoint;
    }

    /**
     * Mirrors {@code assertAcceptedResponseServerOwnership}: exactly one of the two server-continuation
     * handles may name the conversation, because the local work cannot be replayed against either of
     * two owners.
     */
    public static void assertServerOwnership(RunState state) {
        if (io.agenticbox.runner.ServerConversationTracker
                .getServerConversationOwner(state.conversationId(), state.previousResponseId()) != null) {
            return;
        }
        throw new UserError(OWNER_ERROR);
    }

    /**
     * Mirrors {@code assertAcceptedResponseContinuationAuthority}: a resume of an accepted response
     * may not move the state onto another conversation.
     *
     * @param requestedConversationId the conversation this resume was asked to use, or {@code null}
     * @param requestedPreviousResponseId the response id this resume was asked to continue from, or
     *        {@code null}
     */
    public static void assertContinuationAuthority(RunState state, String requestedConversationId,
                                                   String requestedPreviousResponseId) {
        boolean accepted = isAcceptedResponseCheckpoint(state)
                || (RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT.equals(state.stepType())
                    && Boolean.TRUE.equals(state.acceptedResponse()));
        if (!accepted) return;
        assertServerOwnership(state);
        if ((requestedConversationId != null
                    && !requestedConversationId.equals(state.conversationId()))
                || (requestedPreviousResponseId != null
                    && !requestedPreviousResponseId.equals(state.previousResponseId()))) {
            throw new UserError(CONTINUATION_OWNER_ERROR);
        }
    }

    /**
     * Mirrors {@code markAcceptedResponseProcessingStarted}: the local work of an accepted response
     * may begin once, and only against the owner the checkpoint names.
     *
     * @return the state with the processing marker set
     */
    public static RunState markProcessingStarted(RunState state) {
        if (!isAcceptedResponseCheckpoint(state)) return state;
        assertServerOwnership(state);
        return state.withAcceptedResponseProcessingStarted(true);
    }

    /**
     * Mirrors {@code markAcceptedResponseFinalizationStarted}: a terminal output step that follows an
     * accepted response may only be finalized once.
     *
     * @return the state with the finalization marker set
     * @throws UserError when this state already began finalizing
     */
    public static RunState markFinalizationStarted(RunState state) {
        boolean accepted = RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT.equals(state.stepType())
                && Boolean.TRUE.equals(state.acceptedResponse());
        if (!accepted) return state;
        assertServerOwnership(state);
        if (Boolean.TRUE.equals(state.acceptedResponseFinalizationStarted())) {
            throw new UserError(UNFINISHED_FINALIZATION_ERROR);
        }
        return state.withAcceptedResponseFinalizationStarted(true);
    }

    /** True when the checkpoint recorded that a previous process began finalizing this response. */
    public static boolean hasUnfinishedLocalFinalization(RunState state) {
        return RunState.STEP_TYPE_NEXT_STEP_FINAL_OUTPUT.equals(state.stepType())
                && Boolean.TRUE.equals(state.acceptedResponse())
                && Boolean.TRUE.equals(state.acceptedResponseFinalizationStarted());
    }
}
