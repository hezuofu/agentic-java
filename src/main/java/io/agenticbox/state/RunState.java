package io.agenticbox.state;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Model;
import io.agenticbox.guardrail.Guardrails;
import io.agenticbox.tool.ToolGuardrails;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The persisted run state the reference calls {@code RunState}: everything needed to resume an
 * interrupted run — turn bookkeeping, the agent frame stack, pending tool call, usage accounting,
 * guardrail results, approvals and session-write intent.
 *
 * <p>This is the payload behind {@link io.agenticbox.Runner#resume}: the durable checkpoint store
 * holds its JSON form, so {@link #toJson()} / {@link #fromJson(String)} must stay stable. The schema
 * version is validated against {@link RunStateSchema}; the JVM dialect tag keeps checkpoints written
 * by another implementation from being replayed here.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RunState(
        @JsonProperty("$schemaVersion") String schemaVersion,
        String dialect,
        String configurationId,
        @JsonProperty("id") String runId,
        int maxTurns,
        int turns,
        @JsonProperty("currentTurnPersistedItemCount") Integer persistedItemCount,
        @JsonProperty("currentStepType") String stepType,
        String sessionId,
        long revision,
        List<Model.Item> newItems,
        PendingSessionWrite pendingSessionWrite,
        List<String> callIds,
        Model.Usage usage,
        List<ToolGuardrails.InputResult> toolInputGuardrailResults,
        List<ToolGuardrails.OutputResult> toolOutputGuardrailResults,
        List<Guardrails.InputResult> inputGuardrailResults,
        List<Guardrails.OutputResult> outputGuardrailResults,
        Map<String, ApprovalRecord> approvals,
        Map<String, Map<String, String>> approvalInvocations,
        List<Frame> frames,
        String previousResponseId,
        String conversationId,
        @JsonProperty("sandbox")
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Map<String, Object> sandbox,
        com.fasterxml.jackson.databind.JsonNode trace,
        com.fasterxml.jackson.databind.JsonNode currentAgentSpan,
        /** Input staged for admission immediately before the next resumed model call. */
        List<Model.Item> pendingInput,
        /** Tool names each agent already used, keyed by agent name, as {@code toolUseTracker}. */
        Map<String, List<String>> toolUseTracker,
        /**
         * True when the current agent has no run in flight, as {@code noActiveAgentRun} records: a
         * resumed run continues the same agent instead of starting a fresh one. Absent in older
         * checkpoints, which always wrote the flag as {@code false} once a model call completed.
         */
        Boolean noActiveAgentRun,
        /**
         * The reasoning-id policy the run resolved, as {@code reasoningItemIdPolicy}. Absent in older
         * checkpoints and when the run had no policy, where the resumed run falls back to the runner
         * config.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        String reasoningItemIdPolicy,
        /**
         * The session-history transaction the turn was running under, as
         * {@code pendingSessionHistoryTransaction}. Absent when the turn ran without one.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        PendingSessionHistoryTransaction historyTransaction,
        /**
         * Fingerprints of tool invocations whose output this run already committed, as
         * {@code completedToolInvocationEvidence}. Absent when nothing has completed.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        com.fasterxml.jackson.databind.JsonNode completedToolInvocations,
        /**
         * Call ids whose restored history could not pin one invocation, as
         * {@code ambiguousToolInvocationCallIds}. Such a call may never be executed again.
         */
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        com.fasterxml.jackson.databind.JsonNode ambiguousToolInvocationCallIds,
        /**
         * True when the parked step follows a model response the provider already accepted, as
         * {@code responseAccepted} records. Only a server-managed conversation can own such a step.
         */
        @JsonProperty("acceptedResponse")
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean acceptedResponse,
        /**
         * True once this process began the local work of an accepted response, as
         * {@code localProcessingStarted} records.
         */
        @JsonProperty("acceptedResponseProcessingStarted")
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean acceptedResponseProcessingStarted,
        /**
         * True once this process began finalizing an accepted response's terminal output, as
         * {@code localFinalizationStarted} records.
         */
        @JsonProperty("acceptedResponseFinalizationStarted")
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Boolean acceptedResponseFinalizationStarted,
        /**
         * Where the blocked session suffix this turn may rewrite begins, as
         * {@code blockedSessionStartIndex}. Absent when the turn never blocked its output.
         */
        @JsonProperty("blockedSessionStartIndex")
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        Integer blockedSessionStartIndex) {

    /** Step type recorded when a run stops waiting for a human decision. */
    public static final String STEP_TYPE_NEXT_STEP_INTERRUPTION = "next_step_interruption";
    /** Step type recorded when the turn loop continues with another model call. */
    public static final String STEP_TYPE_NEXT_STEP_RUN_AGAIN = "next_step_run_again";
    /** Step type recorded when the turn loop produced its terminal output. */
    public static final String STEP_TYPE_NEXT_STEP_FINAL_OUTPUT = "next_step_final_output";

    private static final ObjectMapper JSON = new ObjectMapper();

    /** One entry of the agent frame stack (handoffs push a frame per agent). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Frame(String agent, List<Model.Item> history, List<Model.Item> pending, int index,
                        Model.Response lastResponse,
                        /**
                         * Serialized wire shape of the tool each pending call names, by call id, as the
                         * reference's serialized processed response keeps it. A resumed run cannot look the
                         * tool up in the agent (sandbox capability tools and discovered MCP tools are not
                         * static actions), so the metadata lets it rebuild a placeholder that fails loudly
                         * instead of rejecting the checkpoint. Absent when nothing is pending or in older
                         * checkpoints.
                         */
                        @JsonProperty("pendingTools")
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                        Map<String, com.fasterxml.jackson.databind.JsonNode> pendingTools) {
        public Frame {
            agent = Objects.requireNonNull(agent, "frame agent");
            history = history == null ? List.of() : List.copyOf(history);
            pending = pending == null ? List.of() : List.copyOf(pending);
            pendingTools = pendingTools == null || pendingTools.isEmpty()
                    ? null : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(pendingTools));
        }

        /** A frame whose last model response is not persisted (a run that never called the model). */
        public Frame(String agent, List<Model.Item> history, List<Model.Item> pending, int index) {
            this(agent, history, pending, index, null, null);
        }

        /** A frame whose pending calls carry no serialized tool metadata. */
        public Frame(String agent, List<Model.Item> history, List<Model.Item> pending, int index,
                     Model.Response lastResponse) {
            this(agent, history, pending, index, lastResponse, null);
        }
    }

    /**
     * State without a sandbox slot. Kept so callers that never touch the sandbox do not have to pass
     * {@code null} for it; the reference writes {@code sandbox: undefined} in exactly that case.
     */
    public RunState(
        String schemaVersion, String dialect, String configurationId, String runId, int maxTurns,
        int turns, Integer persistedItemCount, String stepType, String sessionId, long revision,
        List<Model.Item> newItems, PendingSessionWrite pendingSessionWrite, List<String> callIds,
        Model.Usage usage, List<ToolGuardrails.InputResult> toolInputGuardrailResults,
        List<ToolGuardrails.OutputResult> toolOutputGuardrailResults,
        List<Guardrails.InputResult> inputGuardrailResults,
        List<Guardrails.OutputResult> outputGuardrailResults,
        Map<String, ApprovalRecord> approvals, Map<String, Map<String, String>> approvalInvocations,
        List<Frame> frames, String previousResponseId, String conversationId
    ) {
        this(schemaVersion, dialect, configurationId, runId, maxTurns, turns, persistedItemCount,
            stepType, sessionId, revision, newItems, pendingSessionWrite, callIds, usage,
            toolInputGuardrailResults, toolOutputGuardrailResults, inputGuardrailResults,
            outputGuardrailResults, approvals, approvalInvocations, frames, previousResponseId,
            conversationId, null, null, null, null, null, null, null, null, null, null,
            null, null, null, null);
    }

    /**
     * State with every persisted slot up to {@code reasoningItemIdPolicy} but no session-history
     * transaction; kept for callers that never take part in a session transaction.
     */
    public RunState(
        String schemaVersion, String dialect, String configurationId, String runId, int maxTurns,
        int turns, Integer persistedItemCount, String stepType, String sessionId, long revision,
        List<Model.Item> newItems, PendingSessionWrite pendingSessionWrite, List<String> callIds,
        Model.Usage usage, List<ToolGuardrails.InputResult> toolInputGuardrailResults,
        List<ToolGuardrails.OutputResult> toolOutputGuardrailResults,
        List<Guardrails.InputResult> inputGuardrailResults,
        List<Guardrails.OutputResult> outputGuardrailResults,
        Map<String, ApprovalRecord> approvals, Map<String, Map<String, String>> approvalInvocations,
        List<Frame> frames, String previousResponseId, String conversationId,
        Map<String, Object> sandbox, com.fasterxml.jackson.databind.JsonNode trace,
        com.fasterxml.jackson.databind.JsonNode currentAgentSpan, List<Model.Item> pendingInput,
        Map<String, List<String>> toolUseTracker, Boolean noActiveAgentRun,
        String reasoningItemIdPolicy
    ) {
        this(schemaVersion, dialect, configurationId, runId, maxTurns, turns, persistedItemCount,
            stepType, sessionId, revision, newItems, pendingSessionWrite, callIds, usage,
            toolInputGuardrailResults, toolOutputGuardrailResults, inputGuardrailResults,
            outputGuardrailResults, approvals, approvalInvocations, frames, previousResponseId,
            conversationId, sandbox, trace, currentAgentSpan, pendingInput, toolUseTracker,
            noActiveAgentRun, reasoningItemIdPolicy, null, null, null, null, null, null, null);
    }

    /** State with a sandbox slot but no tracing payload; kept for sandbox-only callers. */
    public RunState(
        String schemaVersion, String dialect, String configurationId, String runId, int maxTurns,
        int turns, Integer persistedItemCount, String stepType, String sessionId, long revision,
        List<Model.Item> newItems, PendingSessionWrite pendingSessionWrite, List<String> callIds,
        Model.Usage usage, List<ToolGuardrails.InputResult> toolInputGuardrailResults,
        List<ToolGuardrails.OutputResult> toolOutputGuardrailResults,
        List<Guardrails.InputResult> inputGuardrailResults,
        List<Guardrails.OutputResult> outputGuardrailResults,
        Map<String, ApprovalRecord> approvals, Map<String, Map<String, String>> approvalInvocations,
        List<Frame> frames, String previousResponseId, String conversationId,
        Map<String, Object> sandbox
    ) {
        this(schemaVersion, dialect, configurationId, runId, maxTurns, turns, persistedItemCount,
            stepType, sessionId, revision, newItems, pendingSessionWrite, callIds, usage,
            toolInputGuardrailResults, toolOutputGuardrailResults, inputGuardrailResults,
            outputGuardrailResults, approvals, approvalInvocations, frames, previousResponseId,
            conversationId, sandbox, null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    public RunState {
        RunStateSchema.requireSupported(schemaVersion);
        if (dialect == null || dialect.isBlank()) {
            throw new IllegalArgumentException("run state requires a dialect");
        }
        if (configurationId == null || configurationId.isBlank()) {
            throw new IllegalArgumentException("run state requires a configurationId");
        }
        if (runId == null || runId.isBlank()) {
            throw new IllegalArgumentException("run state requires a run id");
        }
        if (maxTurns < 1) {
            throw new IllegalArgumentException("run state requires a positive maxTurns");
        }
        if (newItems == null || callIds == null || frames == null || usage == null) {
            throw new IllegalArgumentException("run state requires newItems, callIds, frames and usage");
        }
        newItems = List.copyOf(newItems);
        callIds = List.copyOf(callIds);
        frames = List.copyOf(frames);
        toolInputGuardrailResults =
                toolInputGuardrailResults == null ? List.of() : List.copyOf(toolInputGuardrailResults);
        toolOutputGuardrailResults =
                toolOutputGuardrailResults == null ? List.of() : List.copyOf(toolOutputGuardrailResults);
        inputGuardrailResults =
                inputGuardrailResults == null ? List.of() : List.copyOf(inputGuardrailResults);
        outputGuardrailResults =
                outputGuardrailResults == null ? List.of() : List.copyOf(outputGuardrailResults);
        approvals = approvals == null ? Map.of() : Map.copyOf(approvals);
        approvalInvocations = approvalInvocations == null ? Map.of() : Map.copyOf(approvalInvocations);
        // Jackson turns a persisted JSON null into NullNode; treat it as absent so a round trip
        // compares equal and callers only have to test for null.
        if (trace != null && trace.isNull()) {
            trace = null;
        }
        if (currentAgentSpan != null && currentAgentSpan.isNull()) {
            currentAgentSpan = null;
        }
        if (persistedItemCount != null && persistedItemCount < 0) {
            throw new IllegalArgumentException("persisted item count must not be negative");
        }
        pendingInput = pendingInput == null ? List.of() : List.copyOf(pendingInput);
        if (toolUseTracker == null) {
            toolUseTracker = Map.of();
        } else {
            var copy = new LinkedHashMap<String, List<String>>();
            toolUseTracker.forEach((agent, names) ->
                    copy.put(agent, names == null ? List.of() : List.copyOf(names)));
            toolUseTracker = Map.copyOf(copy);
        }
    }

    /** The checkpoint payload, using the persisted key names. */
    public String toJson() {
        try {
            return JSON.writeValueAsString(this);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Cannot encode run state", failure);
        }
    }

    /** Rebuilds a run state from its persisted form, refusing unknown schema versions. */
    public static RunState fromJson(String data) {
        if (data == null) {
            throw new IllegalArgumentException("run state payload must not be null");
        }
        try {
            return JSON.readValue(data, RunState.class);
        } catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Invalid run state payload", failure);
        }
    }

    /** The persisted record form. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> toRecord() {
        return JSON.convertValue(this, LinkedHashMap.class);
    }

    /** Rebuilds a run state from its persisted record form. */
    public static RunState fromRecord(Map<String, Object> record) {
        if (record == null) {
            throw new IllegalArgumentException("run state record must not be null");
        }
        return JSON.convertValue(record, RunState.class);
    }

    /** True when this state carries a sandbox slot. */
    public boolean hasSandboxState() {
        return sandbox != null;
    }

    /** Same state with {@code sandbox} replaced; the record itself stays immutable. */
    public RunState withSandbox(Map<String, Object> sandbox) {
        return new RunState(
            schemaVersion, dialect, configurationId, runId, maxTurns, turns, persistedItemCount,
            stepType, sessionId, revision, newItems, pendingSessionWrite, callIds, usage,
            toolInputGuardrailResults, toolOutputGuardrailResults, inputGuardrailResults,
            outputGuardrailResults, approvals, approvalInvocations, frames, previousResponseId,
            conversationId, sandbox, trace, currentAgentSpan, pendingInput, toolUseTracker,
            noActiveAgentRun, reasoningItemIdPolicy, null, null, null, acceptedResponse,
            acceptedResponseProcessingStarted, acceptedResponseFinalizationStarted,
            blockedSessionStartIndex);
    }

    /** True when this state carries a tracing payload to restore. */
    public boolean hasTrace() {
        return trace != null && !trace.isNull();
    }

    /** Same state with the tracing payload replaced; the record itself stays immutable. */
    public RunState withTracing(com.fasterxml.jackson.databind.JsonNode trace,
                                com.fasterxml.jackson.databind.JsonNode currentAgentSpan) {
        return new RunState(
            schemaVersion, dialect, configurationId, runId, maxTurns, turns, persistedItemCount,
            stepType, sessionId, revision, newItems, pendingSessionWrite, callIds, usage,
            toolInputGuardrailResults, toolOutputGuardrailResults, inputGuardrailResults,
            outputGuardrailResults, approvals, approvalInvocations, frames, previousResponseId,
            conversationId, sandbox, trace, currentAgentSpan, pendingInput, toolUseTracker,
            noActiveAgentRun, reasoningItemIdPolicy, null, null, null, acceptedResponse,
            acceptedResponseProcessingStarted, acceptedResponseFinalizationStarted,
            blockedSessionStartIndex);
    }

    /** True unless the checkpoint explicitly recorded a finished agent run. */
    public boolean noActiveAgentRunOrTrue() {
        return noActiveAgentRun == null || noActiveAgentRun;
    }

    /** Number of generated items the session has already acknowledged (absent means zero). */
    public int persistedItemCountOrZero() {
        return persistedItemCount == null ? 0 : persistedItemCount;
    }

    /** True when an unacknowledged session append travels with this checkpoint. */
    public boolean hasPendingSessionWrite() {
        return pendingSessionWrite != null;
    }

    /** Same state carrying the accepted-response marker, or without it when {@code value} is false. */
    public RunState withAcceptedResponse(boolean value) {
        return copy(value ? Boolean.TRUE : null, acceptedResponseProcessingStarted,
                acceptedResponseFinalizationStarted);
    }

    /** Same state carrying the local-processing marker of an accepted response. */
    public RunState withAcceptedResponseProcessingStarted(boolean value) {
        return copy(acceptedResponse, value ? Boolean.TRUE : null,
                acceptedResponseFinalizationStarted);
    }

    /** Same state carrying the local-finalization marker of an accepted response. */
    public RunState withAcceptedResponseFinalizationStarted(boolean value) {
        return copy(acceptedResponse, acceptedResponseProcessingStarted,
                value ? Boolean.TRUE : null);
    }

    private RunState copy(Boolean accepted, Boolean processingStarted, Boolean finalizationStarted) {
        return new RunState(
            schemaVersion, dialect, configurationId, runId, maxTurns, turns, persistedItemCount,
            stepType, sessionId, revision, newItems, pendingSessionWrite, callIds, usage,
            toolInputGuardrailResults, toolOutputGuardrailResults, inputGuardrailResults,
            outputGuardrailResults, approvals, approvalInvocations, frames, previousResponseId,
            conversationId, sandbox, trace, currentAgentSpan, pendingInput, toolUseTracker,
            noActiveAgentRun, reasoningItemIdPolicy, historyTransaction, completedToolInvocations,
            ambiguousToolInvocationCallIds, accepted, processingStarted, finalizationStarted,
            blockedSessionStartIndex);
    }

    /**
     * Same state with the acknowledged-item count replaced. A resumed run whose checkpoint claimed a
     * persistence it can no longer prove restarts the turn's write from this value.
     */
    public RunState withPersistedItemCount(int persisted) {
        if (persisted < 0 || persisted > newItems.size()) {
            throw new IllegalArgumentException("persistedItemCount outside the generated items");
        }
        return new RunState(
            schemaVersion, dialect, configurationId, runId, maxTurns, turns, persisted,
            stepType, sessionId, revision, newItems, pendingSessionWrite, callIds, usage,
            toolInputGuardrailResults, toolOutputGuardrailResults, inputGuardrailResults,
            outputGuardrailResults, approvals, approvalInvocations, frames, previousResponseId,
            conversationId, sandbox, trace, currentAgentSpan, pendingInput, toolUseTracker,
            noActiveAgentRun, reasoningItemIdPolicy, null, null, null, acceptedResponse,
            acceptedResponseProcessingStarted, acceptedResponseFinalizationStarted,
            blockedSessionStartIndex);
    }

    /** Same state with the pending session write replaced; the record itself stays immutable. */
    public RunState withPendingSessionWrite(PendingSessionWrite pending) {
        return new RunState(
            schemaVersion, dialect, configurationId, runId, maxTurns, turns, persistedItemCount,
            stepType, sessionId, revision, newItems, pending, callIds, usage,
            toolInputGuardrailResults, toolOutputGuardrailResults, inputGuardrailResults,
            outputGuardrailResults, approvals, approvalInvocations, frames, previousResponseId,
            conversationId, sandbox, trace, currentAgentSpan, pendingInput, toolUseTracker,
            noActiveAgentRun, reasoningItemIdPolicy, null, null, null, acceptedResponse,
            acceptedResponseProcessingStarted, acceptedResponseFinalizationStarted,
            blockedSessionStartIndex);
    }

    /**
     * Generated items the pending write owns, i.e. the ones that still have to reach the session.
     *
     * <p>Mirrors {@code getPendingSessionWriteAppendItems}: the slice of generated items between the
     * already-persisted count and the persisted count. Normalisation for persistence
     * ({@code SessionItems.normalizeItemsForSessionPersistence}) happens in the store, so this
     * keeps the typed items; the reference also folds in a session-history transaction prefix,
     * which the JVM dialect does not persist.
     *
     * @throws io.agenticbox.error.UserError when no owned, persistable item remains
     */
    public List<Model.Item> pendingSessionWriteAppendItems() {
        return pendingSessionWriteAppendItems(pendingSessionWrite);
    }

    /**
     * Append items for a write that runs under a session-history transaction: the transaction's
     * input prefix goes in front of the items this write owns, and the prefix must be bound to the
     * same session. Mirrors the prefix half of {@code getPendingSessionWriteAppendItems}.
     *
     * @throws io.agenticbox.error.UserError when the prefix has no session binding, or binds another
     */
    public List<Model.Item> pendingSessionWriteAppendItems(
            PendingSessionWrite pending, List<Model.Item> inputPrefix, String prefixSessionId) {
        List<Model.Item> owned = pendingSessionWriteAppendItems(pending);
        assertTransactionPrefixBinding(pending, inputPrefix, prefixSessionId);
        List<Model.Item> prefix = inputPrefix == null ? List.of() : inputPrefix;
        if (prefix.isEmpty()) return owned;
        var combined = new java.util.ArrayList<Model.Item>(prefix.size() + owned.size());
        combined.addAll(prefix);
        combined.addAll(owned);
        return List.copyOf(combined);
    }

    /**
     * Checks that a transaction's input prefix is bound to the session the write belongs to.
     *
     * @throws io.agenticbox.error.UserError when the prefix has no binding or binds another session
     */
    public static void assertTransactionPrefixBinding(
            PendingSessionWrite pending, List<Model.Item> inputPrefix, String prefixSessionId) {
        if (pending == null) return;
        boolean carriesPrefix = inputPrefix != null && !inputPrefix.isEmpty();
        if ((carriesPrefix && prefixSessionId == null)
                || (prefixSessionId != null && !prefixSessionId.equals(pending.sessionId()))) {
            throw new io.agenticbox.error.UserError(
                    "RunState pending Session write input is missing its transaction-aware Session binding.");
        }
    }

    /** Slice variant used while validating a checkpoint before the write is installed. */
    public List<Model.Item> pendingSessionWriteAppendItems(PendingSessionWrite pending) {
        if (pending == null) {
            throw new io.agenticbox.error.UserError(
                    "RunState has no pending Session write to read items from.");
        }
        int from = pending.alreadyPersistedCount();
        int to = pending.persistedItemCount();
        if (from < 0 || to < from || to > newItems.size()) {
            throw new io.agenticbox.error.UserError(
                    "RunState pending Session write item range is out of bounds.");
        }
        List<Model.Item> owned = newItems.subList(from, to);
        if (owned.isEmpty()) {
            throw new io.agenticbox.error.UserError(
                    "RunState pending Session write does not own a persistable generated item.");
        }
        return List.copyOf(owned);
    }
}
