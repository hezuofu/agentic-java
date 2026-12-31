package io.agenticbox.run;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.agenticbox.Agent;
import io.agenticbox.approval.ApprovalRecord;
import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.items.RunToolApprovalItem;
import io.agenticbox.tool.invocation.ToolInvocationFingerprint;
import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The approval surface of the TypeScript {@code RunContext}.
 *
 * <p>{@code runContext.ts} keeps one mutable object per run: tool-wide {@code approvals}, hosted MCP
 * {@code hostedMcpApprovals}, per-agent {@code functionApprovalState} (per-agent records, legacy
 * records and pending local MCP {@code mcpCalls}), per-agent {@code approvalInvocations} and
 * per-agent {@code toolApprovalsByAgent}. This class ports exactly that state plus the lookup and
 * validation rules that {@code toolInvocation.ts} and the run loop call into.</p>
 *
 * <p>Division of labour on the JVM side: {@link io.agenticbox.tools.hosted.RunContext} carries the
 * run identity ({@code runId}/{@code agent}/{@code callId}); this class carries the approval state.
 * A future mutable {@code RunContext} can hold both, but the behaviour ported here is the whole
 * approval state machine, so nothing is stubbed.</p>
 *
 * <p>Deliberate JVM differences, all documented where they occur:</p>
 * <ul>
 *   <li>{@code getFunctionToolLookupKey} lives in {@code items.ItemSupport}; the same
 *       {@code JSON.stringify([...])} encoding is re-applied here so approval keys stay
 *       byte-identical to the TypeScript ones.</li>
 *   <li>{@code mcpApprovalRequests} is an identity map (not weak) keyed by the approval item
 *       instance; the lifetime is the run, which matches the TypeScript {@code WeakMap} in
 *       practice.</li>
 * </ul>
 */
public final class RunApprovals {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Set<String> COMPUTER_APPROVAL_TOOL_NAMES =
            Set.of("computer", "computer_use_preview");

    private static final String FUNC_PER_CALL_MESSAGE =
            "A local MCP approval requires a fresh tool call ID.";

    /** Tool-wide approval records keyed by tool state key. */
    private final Map<String, ApprovalRecord> approvals = new LinkedHashMap<>();

    /** Hosted MCP approval records keyed by hosted MCP state key. */
    private final Map<String, ApprovalRecord> hostedMcpApprovals = new LinkedHashMap<>();

    /** Legacy function approvals keyed by the pre-agent record key. */
    private final Map<String, ApprovalRecord> legacyFunctionApprovals = new LinkedHashMap<>();

    /** Per-agent function approval records keyed by tool state key. */
    private final Map<Agent, Map<String, ApprovalRecord>> functionApprovalsByAgent =
            new IdentityHashMap<>();

    /** Per-agent tool approval records keyed by tool state key. */
    private final Map<Agent, Map<String, ApprovalRecord>> toolApprovalsByAgent =
            new IdentityHashMap<>();

    /** Per-agent decided-invocation fingerprints keyed by call ID. */
    private final Map<Agent, Map<String, String>> approvalInvocations = new IdentityHashMap<>();

    /** Per-agent pending local MCP calls keyed by call ID. */
    private final Map<Agent, Map<String, McpApprovalCall>> mcpCalls = new IdentityHashMap<>();

    /** Approval-item instance to MCP binding, mirroring {@code mcpApprovalRequests}. */
    private final Map<RunToolApprovalItem, String> mcpApprovalRequests =
            Collections.synchronizedMap(new IdentityHashMap<>());

    // ------------------------------------------------------------------
    // Result types
    // ------------------------------------------------------------------

    /** The canonical identity of one validated invocation. */
    public record Invocation(String callId, String fingerprint) {
    }

    /** One resolved approval lookup: the decision, the records that produced it and exactness. */
    public record Resolution(boolean decision, List<ApprovalRecord> entries, boolean exact) {
        public Resolution {
            entries = List.copyOf(entries);
        }
    }

    // ------------------------------------------------------------------
    // Invocation validation
    // ------------------------------------------------------------------

    /**
     * Fails closed when an agent-local call ID with a per-call decision is reused for a different
     * invocation. Mirrors {@code _validateAgentApprovalInvocation}.
     */
    public void validateAgentApprovalInvocation(Agent agent, String callId, String fingerprint) {
        Map<String, String> invocations = approvalInvocations.get(agent);
        String decided = invocations != null ? invocations.get(callId) : null;
        if (decided != null && !decided.equals(fingerprint)) {
            throw new ModelBehaviorException("Tool call ID " + callId
                    + " was reused for a different invocation after an approval decision.");
        }
    }

    /**
     * Validates a canonical tool invocation before approval lookup or execution. Mirrors
     * {@code _validateToolInvocation}.
     *
     * @param agent    the agent that owns the call
     * @param toolName the tool name used for the fingerprint (canonicalisation happens inside)
     * @param rawItem  the raw approval-capable tool call
     * @return the call ID and fingerprint
     * @throws ModelBehaviorError when the call has no usable call ID or reuses a decided call ID
     */
    public Invocation validateToolInvocation(Agent agent, String toolName, JsonNode rawItem) {
        String callId = ToolInvocationFingerprint.getToolInvocationCallId(rawItem);
        if (callId == null || callId.isEmpty()) {
            throw new ModelBehaviorException("Tool invocation is missing a non-empty call ID.");
        }
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint(toolName, rawItem);
        validateAgentApprovalInvocation(agent, callId, fingerprint);
        return new Invocation(callId, fingerprint);
    }

    /** {@link #validateToolInvocation(Agent, String, JsonNode)} for a protocol item. */
    public Invocation validateToolInvocation(Agent agent, String toolName, ModelItem rawItem) {
        Objects.requireNonNull(rawItem, "rawItem");
        return validateToolInvocation(agent, toolName, rawItem.toJson());
    }

    // ------------------------------------------------------------------
    // Local MCP call registration and bindings
    // ------------------------------------------------------------------

    /**
     * Registers a function call that may carry a per-call approval. Mirrors
     * {@code _registerFunctionCall}.
     *
     * @return the binding token when a fresh per-call binding was created, otherwise {@code null}
     *         (either the call already carries the same binding, or the tool is not per-call)
     * @throws ModelBehaviorError when the call ID is already owned by another invocation
     */
    public String registerFunctionCall(Agent agent, String callId, boolean perCall) {
        return registerFunctionCall(agent, callId, perCall, null);
    }

    /** {@link #registerFunctionCall(Agent, String, boolean)} with a caller-supplied binding. */
    public String registerFunctionCall(Agent agent, String callId, boolean perCall, String binding) {
        Objects.requireNonNull(agent, "agent");
        Map<String, McpApprovalCall> calls = mcpCalls.get(agent);
        McpApprovalCall current = calls != null ? calls.get(callId) : null;
        if (current != null && Objects.equals(current.binding(), binding)) {
            return null;
        }
        Map<String, String> invocations = approvalInvocations.get(agent);
        if (current != null || (perCall && invocations != null && invocations.containsKey(callId))) {
            throw new ModelBehaviorException(FUNC_PER_CALL_MESSAGE);
        }
        if (!perCall) {
            return null;
        }
        Map<String, McpApprovalCall> target = calls;
        if (target == null) {
            target = new LinkedHashMap<>();
            mcpCalls.put(agent, target);
        }
        String token = binding != null ? binding : UUID.randomUUID().toString();
        target.put(callId, new McpApprovalCall(token, null));
        return token;
    }

    /** Pending local MCP calls for one agent, or {@code null} when none were registered. */
    public Map<String, McpApprovalCall> mcpApprovalCalls(Agent agent) {
        return mcpCalls.get(agent);
    }

    /** Records the live decision of a pending call without clearing the binding. */
    public void setMcpCallLiveDecision(Agent agent, String callId, Boolean decision) {
        Map<String, McpApprovalCall> calls = mcpCalls.get(agent);
        McpApprovalCall current = calls != null ? calls.get(callId) : null;
        if (current == null) {
            throw new ModelBehaviorException(FUNC_PER_CALL_MESSAGE);
        }
        calls.put(callId, current.withLiveDecision(decision));
    }

    /**
     * Binds a newly issued approval request, or preserves the original owner on a snapshot.
     * Mirrors {@code _bindMcpApprovalRequest}.
     */
    public void bindMcpApprovalRequest(RunToolApprovalItem item) {
        bindMcpApprovalRequest(item, null);
    }

    /** {@link #bindMcpApprovalRequest(RunToolApprovalItem)} seeding the binding from {@code source}. */
    public void bindMcpApprovalRequest(RunToolApprovalItem item, RunToolApprovalItem source) {
        if (item == null) {
            return;
        }
        ModelItem rawItem = item.rawItem();
        if (rawItem == null || !"function_call".equals(rawItem.type())) {
            return;
        }
        String binding;
        if (source != null) {
            binding = mcpApprovalRequests.get(source);
        } else {
            Map<String, McpApprovalCall> calls = perAgentCalls(item.agent());
            McpApprovalCall call = calls != null ? calls.get(callId(rawItem)) : null;
            binding = call != null ? call.binding() : null;
        }
        if (binding != null) {
            mcpApprovalRequests.put(item, binding);
        }
    }

    /** The MCP binding recorded for an approval item, or {@code null}. */
    public String mcpApprovalRequestBinding(RunToolApprovalItem item) {
        return item != null ? mcpApprovalRequests.get(item) : null;
    }

    /**
     * Clears pending local MCP calls once their connection ends. Mirrors
     * {@code _clearMcpApprovalCalls}: calls whose binding has a fingerprint are dropped, matching
     * invocations are forgotten and the per-call decisions are omitted from the approval records.
     *
     * @param bindings binding token to invocation fingerprint
     */
    public void clearMcpApprovalCalls(Map<String, String> bindings) {
        if (bindings == null || bindings.isEmpty()) {
            return;
        }
        for (Map.Entry<Agent, Map<String, McpApprovalCall>> entry
                : new ArrayList<>(mcpCalls.entrySet())) {
            Agent agent = entry.getKey();
            Map<String, McpApprovalCall> calls = entry.getValue();
            Map<String, String> invocations = approvalInvocations.get(agent);
            Set<String> decided = new LinkedHashSet<>();
            for (Map.Entry<String, McpApprovalCall> call : new ArrayList<>(calls.entrySet())) {
                String fingerprint = bindings.get(call.getValue().binding());
                if (fingerprint == null) {
                    continue;
                }
                String id = call.getKey();
                calls.remove(id);
                // A pending call can share an ID with a non-function decision.
                if (invocations != null && fingerprint.equals(invocations.get(id))) {
                    invocations.remove(id);
                    decided.add(id);
                }
            }
            if (calls.isEmpty()) {
                mcpCalls.remove(agent);
            }
            if (decided.isEmpty()) {
                continue;
            }
            if (invocations != null && invocations.isEmpty()) {
                approvalInvocations.remove(agent);
            }
            Map<String, ApprovalRecord> records = functionApprovalsByAgent.get(agent);
            if (records == null) {
                continue;
            }
            for (Map.Entry<String, ApprovalRecord> record : new ArrayList<>(records.entrySet())) {
                ApprovalRecord value = record.getValue().normalized();
                if (value.approved().stream().noneMatch(decided::contains)
                        && value.rejected().stream().noneMatch(decided::contains)) {
                    continue;
                }
                ApprovalRecord trimmed = omitCallDecisions(value, decided);
                if (trimmed.approved().isEmpty() && trimmed.rejected().isEmpty()
                        && trimmed.defaultDecision() == null) {
                    records.remove(record.getKey());
                } else {
                    records.put(record.getKey(), trimmed);
                }
            }
            if (records.isEmpty()) {
                functionApprovalsByAgent.remove(agent);
            }
        }
    }

    // ------------------------------------------------------------------
    // Approval lookup
    // ------------------------------------------------------------------

    /** Mirrors {@code isToolApproved} without an owning agent. */
    public Boolean isToolApproved(String toolName, String callId) {
        return isToolApproved(toolName, callId, true, null);
    }

    /** Mirrors {@code isToolApproved} without an owning agent, with an explicit alias switch. */
    public Boolean isToolApproved(String toolName, String callId, boolean functionTool) {
        return isToolApproved(toolName, callId, functionTool, null);
    }

    /**
     * Mirrors {@code isToolApproved}. With an agent, only that agent's function records and the
     * legacy records are consulted; without one, the tool-wide records are consulted as well.
     *
     * @return {@code true} when approved, {@code false} when blocked, {@code null} when undecided
     */
    public Boolean isToolApproved(String toolName, String callId, boolean functionTool, Agent agent) {
        if (agent != null) {
            Resolution resolution =
                    resolveFunctionApprovalEntryGroups(agent, toolName, callId, true, functionTool);
            return resolution != null ? resolution.decision() : null;
        }
        boolean includeFunctionState = functionTool
                || legacyStateKeyFromStateKey(toolName) != null;
        List<ApprovalRecord> entries = new ArrayList<>(approvalEntries(toolName, functionTool));
        if (includeFunctionState) {
            entries.addAll(legacyFunctionApprovalEntries(toolName));
            entries.addAll(functionApprovalEntries(toolName, functionTool, null));
        }
        return resolveApprovalEntries(entries, callId);
    }

    /** Mirrors {@code _resolveToolInvocationApproval}. */
    public Boolean resolveToolInvocationApproval(Agent agent, String toolName, JsonNode rawItem) {
        Resolution resolution = resolveToolInvocationApprovalEntries(agent, toolName, rawItem);
        return resolution != null ? resolution.decision() : null;
    }

    /**
     * Resolves the decision of one invocation, including the records that produced it.
     * Mirrors {@code #resolveToolInvocationApprovalEntries}.
     */
    public Resolution resolveToolInvocationApprovalEntries(
            Agent agent, String toolName, JsonNode rawItem) {
        Invocation invocation = validateToolInvocation(agent, toolName, rawItem);
        String callId = invocation.callId();
        String fingerprint = invocation.fingerprint();
        boolean ownsDecision = fingerprint.equals(invocationFingerprint(agent, callId));
        if (isFunctionCall(rawItem)) {
            return resolveFunctionApprovalEntryGroups(
                    agent, toolName, callId, ownsDecision, false);
        }
        List<ApprovalRecord> entries = toolApprovalEntries(toolName, agent);
        if (ownsDecision) {
            Boolean exactDecision = resolveExactApprovalEntries(entries, callId);
            if (exactDecision != null) {
                return new Resolution(exactDecision, entries, true);
            }
        }
        List<ApprovalRecord> stickyEntries =
                ToolInvocationFingerprint.hasHostedMcpApprovalRequestIdentity(rawItem)
                        ? hostedMcpApprovalEntries(toolName)
                        : approvalEntries(toolName, false);
        Boolean decision = resolveStickyApprovalEntries(stickyEntries);
        return decision != null ? new Resolution(decision, stickyEntries, false) : null;
    }

    /** Mirrors {@code _getFunctionRejectionMessage}. */
    public String getFunctionRejectionMessage(String toolName, String callId, Agent agent) {
        Resolution resolution = resolveFunctionApprovalEntryGroups(agent, toolName, callId);
        if (resolution == null || resolution.decision()) {
            return null;
        }
        return rejectionMessageForRejectedCall(resolution.entries(), callId);
    }

    /** Mirrors {@code _getToolInvocationRejectionMessage}. */
    public String getToolInvocationRejectionMessage(Agent agent, String toolName, JsonNode rawItem) {
        Resolution resolution = resolveToolInvocationApprovalEntries(agent, toolName, rawItem);
        if (resolution == null || resolution.decision()) {
            return null;
        }
        if (resolution.exact()) {
            String callId = ToolInvocationFingerprint.getToolInvocationCallId(rawItem);
            return rejectionMessageForRejectedCall(resolution.entries(), callId);
        }
        return stickyRejectionMessage(resolution.entries());
    }

    /** The decided-invocation fingerprint recorded for one call ID, or {@code null}. */
    public String invocationFingerprint(Agent agent, String callId) {
        Map<String, String> invocations = approvalInvocations.get(agent);
        return invocations != null ? invocations.get(callId) : null;
    }

    // ------------------------------------------------------------------
    // State writers (the hooks a run loop uses once it is ported)
    // ------------------------------------------------------------------

    /** Replaces the record stored for one tool-wide state key, removing it when empty. */
    public void setApprovalRecord(String stateKey, ApprovalRecord record) {
        putOrRemove(approvals, stateKey, record);
    }

    /** The tool-wide record stored for one state key, or {@code null}. */
    public ApprovalRecord approvalRecord(String stateKey) {
        return approvals.get(stateKey);
    }

    /** A live view of the tool-wide approval map. */
    public Map<String, ApprovalRecord> approvals() {
        return approvals;
    }

    /** Replaces the hosted MCP record stored for one hosted state key. */
    public void setHostedMcpApproval(String stateKey, ApprovalRecord record) {
        putOrRemove(hostedMcpApprovals, stateKey, record);
    }

    /** Replaces the legacy function approval stored for one key. */
    public void setLegacyFunctionApproval(String key, ApprovalRecord record) {
        putOrRemove(legacyFunctionApprovals, key, record);
    }

    /** Replaces the function approval stored for one agent and tool state key. */
    public void setFunctionApproval(Agent agent, String stateKey, ApprovalRecord record) {
        putOrRemove(functionApprovalMap(agent), stateKey, record);
    }

    /** Replaces the tool approval stored for one agent and tool state key. */
    public void setToolApproval(Agent agent, String stateKey, ApprovalRecord record) {
        putOrRemove(toolApprovalMap(agent), stateKey, record);
    }

    /** Records that a call ID was decided for this fingerprint. */
    public void recordInvocation(Agent agent, String callId, String fingerprint) {
        invocationMap(agent).put(callId, fingerprint);
    }

    // ------------------------------------------------------------------
    // Resolution internals
    // ------------------------------------------------------------------

    private Boolean resolveApprovalEntries(List<ApprovalRecord> entries, String callId) {
        Boolean exact = resolveExactApprovalEntries(entries, callId);
        return exact != null ? exact : resolveStickyApprovalEntries(entries);
    }

    private Boolean resolveExactApprovalEntries(List<ApprovalRecord> entries, String callId) {
        // TypeScript only treats the per-call ID lists as exact decisions; the blanket forms are
        // sticky and are resolved by #resolveStickyApprovalEntries.
        boolean approved = entries.stream().anyMatch(entry -> entry.approved().contains(callId));
        boolean rejected = entries.stream().anyMatch(entry -> entry.rejected().contains(callId));
        if (approved && rejected) {
            // Mirrors the TypeScript warning: approval takes precedence.
            return true;
        }
        if (approved) {
            return true;
        }
        if (rejected) {
            return false;
        }
        return null;
    }

    /** Mirrors {@code #resolveApprovalEntryGroups}. */
    private Resolution resolveApprovalEntryGroups(
            List<List<ApprovalRecord>> groups,
            String callId,
            boolean includeExactDecisions,
            boolean perCall) {
        if (includeExactDecisions) {
            // Legacy records have no issuing agent or MCP invocation binding.
            List<List<ApprovalRecord>> considered =
                    perCall ? groups.subList(0, Math.min(1, groups.size())) : groups;
            for (List<ApprovalRecord> entries : considered) {
                Boolean decision = resolveExactApprovalEntries(entries, callId);
                if (decision != null) {
                    return new Resolution(decision, entries, true);
                }
            }
        }
        for (List<ApprovalRecord> entries : groups) {
            if (perCall) {
                // Never inherit a blanket grant. Still honor a standing rejection.
                boolean standingRejection = entries.stream()
                        .anyMatch(entry -> Boolean.FALSE.equals(entry.approvalDefault()));
                if (standingRejection) {
                    return new Resolution(false, entries, false);
                }
                continue;
            }
            Boolean decision = resolveStickyApprovalEntries(entries);
            if (decision != null) {
                return new Resolution(decision, entries, false);
            }
        }
        return null;
    }

    /** Mirrors {@code #resolveFunctionApprovalEntryGroups}. */
    private Resolution resolveFunctionApprovalEntryGroups(
            Agent agent, String toolName, String callId) {
        return resolveFunctionApprovalEntryGroups(agent, toolName, callId, true, false);
    }

    private Resolution resolveFunctionApprovalEntryGroups(
            Agent agent,
            String toolName,
            String callId,
            boolean includeExactDecisions,
            boolean includeFunctionAliases) {
        Map<String, McpApprovalCall> calls = mcpCalls.get(agent);
        boolean perCall = calls != null && calls.containsKey(callId);
        Map<String, String> invocations = approvalInvocations.get(agent);
        boolean invocationDecided = invocations != null && invocations.containsKey(callId);
        return resolveApprovalEntryGroups(
                List.of(
                        functionApprovalEntries(toolName, includeFunctionAliases, agent),
                        legacyFunctionApprovalEntries(toolName)),
                callId,
                includeExactDecisions && (!perCall || invocationDecided),
                perCall);
    }

    private Boolean resolveStickyApprovalEntries(List<ApprovalRecord> entries) {
        boolean permanentApproval = entries.stream()
                .anyMatch(entry -> Boolean.TRUE.equals(entry.approvalDefault()));
        boolean permanentRejection = entries.stream()
                .anyMatch(entry -> Boolean.FALSE.equals(entry.approvalDefault()));
        if (permanentApproval && permanentRejection) {
            // Mirrors the TypeScript warning: approval takes precedence.
            return true;
        }
        if (permanentApproval) {
            return true;
        }
        if (permanentRejection) {
            return false;
        }
        return null;
    }

    private String rejectionMessageForRejectedCall(
            List<ApprovalRecord> entries, String callId) {
        for (ApprovalRecord entry : entries) {
            Map<String, String> messages = entry.messages();
            if (messages != null && messages.get(callId) != null) {
                return messages.get(callId);
            }
        }
        if (entries.stream().anyMatch(entry -> entry.rejected().contains(callId))) {
            return null;
        }
        return stickyRejectionMessage(entries);
    }

    private String stickyRejectionMessage(List<ApprovalRecord> entries) {
        for (ApprovalRecord entry : entries) {
            if (Boolean.FALSE.equals(entry.approvalDefault())) {
                return entry.stickyRejectMessage();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Entry lookups
    // ------------------------------------------------------------------

    private List<ApprovalRecord> approvalEntries(String toolName, boolean includeFunctionAliases) {
        List<ApprovalRecord> entries = new ArrayList<>();
        for (String candidate : approvalToolNameCandidates(toolName, includeFunctionAliases)) {
            ApprovalRecord record = approvals.get(candidate);
            if (record != null) {
                entries.add(record);
            }
        }
        return entries;
    }

    private List<ApprovalRecord> toolApprovalEntries(String toolName, Agent agent) {
        Map<String, ApprovalRecord> byTool = toolApprovalsByAgent.get(agent);
        if (byTool == null) {
            return List.of();
        }
        List<ApprovalRecord> entries = new ArrayList<>();
        for (String candidate : approvalToolNameCandidates(toolName, false)) {
            ApprovalRecord record = byTool.get(candidate);
            if (record != null) {
                entries.add(record);
            }
        }
        return entries;
    }

    private List<ApprovalRecord> hostedMcpApprovalEntries(String stateKey) {
        ApprovalRecord record = hostedMcpApprovals.get(stateKey);
        return record != null ? List.of(record) : List.of();
    }

    private List<ApprovalRecord> functionApprovalEntries(
            String toolName, boolean includeFunctionAliases, Agent agent) {
        List<String> candidates = approvalToolNameCandidates(toolName, includeFunctionAliases);
        List<ApprovalRecord> entries = new ArrayList<>();
        if (agent != null) {
            collectFunctionEntries(functionApprovalsByAgent.get(agent), candidates, agent, entries);
            return entries;
        }
        for (Map.Entry<Agent, Map<String, ApprovalRecord>> owner
                : functionApprovalsByAgent.entrySet()) {
            collectFunctionEntries(owner.getValue(), candidates, owner.getKey(), entries);
        }
        return entries;
    }

    private void collectFunctionEntries(
            Map<String, ApprovalRecord> records,
            List<String> candidates,
            Agent owner,
            List<ApprovalRecord> out) {
        if (records == null) {
            return;
        }
        for (String key : candidates) {
            ApprovalRecord record = records.get(key);
            if (record != null) {
                out.add(effectiveFunctionApproval(owner, record));
            }
        }
    }

    private List<ApprovalRecord> legacyFunctionApprovalEntries(String toolName) {
        String legacyToolName = legacyStateKeyFromStateKey(toolName);
        String resolved = legacyToolName != null ? legacyToolName : toolName;
        List<ApprovalRecord> entries = new ArrayList<>();
        for (String candidate : approvalToolNameCandidates(resolved, true)) {
            ApprovalRecord record = legacyFunctionApprovals.get(candidate);
            if (record != null) {
                entries.add(record);
            }
        }
        return entries;
    }

    /**
     * At lookup time an older checkpoint may have added an approval before a later restore
     * registered an MCP binding for the same call ID. Mirrors {@code #effectiveFunctionApproval}.
     */
    private ApprovalRecord effectiveFunctionApproval(Agent owner, ApprovalRecord record) {
        Map<String, McpApprovalCall> calls = perAgentCalls(owner);
        if (calls == null || record.approved().isEmpty()) {
            return record;
        }
        List<String> approved = new ArrayList<>();
        for (String id : record.approved()) {
            McpApprovalCall call = calls.get(id);
            if (call == null || Boolean.TRUE.equals(call.liveDecision())) {
                approved.add(id);
            }
        }
        if (approved.size() == record.approved().size()) {
            return record;
        }
        return record.toBuilder().approved(false).approvedIds(approved).build();
    }

    private Map<String, McpApprovalCall> perAgentCalls(Agent agent) {
        return agent != null ? mcpCalls.get(agent) : null;
    }

    private Map<String, ApprovalRecord> functionApprovalMap(Agent agent) {
        return functionApprovalsByAgent.computeIfAbsent(agent, key -> new LinkedHashMap<>());
    }

    private Map<String, ApprovalRecord> toolApprovalMap(Agent agent) {
        return toolApprovalsByAgent.computeIfAbsent(agent, key -> new LinkedHashMap<>());
    }

    private Map<String, String> invocationMap(Agent agent) {
        return approvalInvocations.computeIfAbsent(agent, key -> new LinkedHashMap<>());
    }

    private static void putOrRemove(
            Map<String, ApprovalRecord> records, String key, ApprovalRecord record) {
        if (record == null || record.isEmpty()) {
            records.remove(key);
        } else {
            records.put(key, record);
        }
    }

    private static ApprovalRecord omitCallDecisions(ApprovalRecord record, Set<String> callIds) {
        List<String> approved = new ArrayList<>();
        for (String id : record.approved()) {
            if (!callIds.contains(id)) {
                approved.add(id);
            }
        }
        List<String> rejected = new ArrayList<>();
        for (String id : record.rejected()) {
            if (!callIds.contains(id)) {
                rejected.add(id);
            }
        }
        Map<String, String> messages = record.messages();
        Map<String, String> keptMessages = null;
        if (messages != null) {
            keptMessages = new LinkedHashMap<>();
            for (Map.Entry<String, String> message : messages.entrySet()) {
                if (!callIds.contains(message.getKey())) {
                    keptMessages.put(message.getKey(), message.getValue());
                }
            }
        }
        return ApprovalRecord.builder()
                .defaultDecision(record.defaultDecision())
                .approved(record.approvesAll())
                .rejected(record.rejectsAll())
                .approvedIds(approved)
                .rejectedIds(rejected)
                .messages(keptMessages)
                .stickyRejectMessage(record.stickyRejectMessage())
                .build();
    }

    // ------------------------------------------------------------------
    // Tool name candidates and state keys
    // ------------------------------------------------------------------

    /** Mirrors {@code getApprovalToolNameCandidates}. */
    private static List<String> approvalToolNameCandidates(
            String toolName, boolean includeFunctionAliases) {
        if (COMPUTER_APPROVAL_TOOL_NAMES.contains(toolName)) {
            return "computer".equals(toolName)
                    ? List.of("computer", "computer_use_preview")
                    : List.of("computer_use_preview", "computer");
        }
        if (includeFunctionAliases && (toolName == null || !toolName.startsWith("["))) {
            String bareFunctionKey = functionToolLookupKey(toolName, null);
            return bareFunctionKey != null ? List.of(toolName, bareFunctionKey) : List.of(toolName);
        }
        return List.of(toolName);
    }

    /**
     * Mirrors {@code getFunctionToolStateKeyForCall}: the state key of a call, falling back to the
     * supplied name.
     */
    public static String functionToolStateKeyForCall(JsonNode toolCall, String fallbackName) {
        String name = text(toolCall, "name");
        String namespace = text(toolCall, "namespace");
        String key = functionToolLookupKey(name != null ? name : fallbackName, namespace);
        return key != null ? key : fallbackName;
    }

    /** Mirrors {@code getFunctionToolLookupKey}; the key is {@code JSON.stringify([...])}. */
    public static String functionToolLookupKey(String name, String namespace) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        if (namespace != null && !namespace.isEmpty() && namespace.equals(name)) {
            return encodeLookupKey(List.of("deferred_top_level", name));
        }
        if (namespace != null && !namespace.isEmpty()) {
            return encodeLookupKey(List.of("namespaced", namespace, name));
        }
        return encodeLookupKey(List.of("bare", name));
    }

    /** Mirrors {@code getFunctionToolLegacyStateKeyFromStateKey}. */
    public static String legacyStateKeyFromStateKey(String stateKey) {
        if (stateKey == null) {
            return null;
        }
        JsonNode parts;
        try {
            parts = MAPPER.readTree(stateKey);
        } catch (JsonProcessingException e) {
            return null;
        }
        if (parts == null || !parts.isArray()) {
            return null;
        }
        ArrayNode array = (ArrayNode) parts;
        String head = array.size() > 0 && array.get(0).isTextual() ? array.get(0).textValue() : null;
        if (("bare".equals(head) || "deferred_top_level".equals(head))
                && array.size() == 2 && isText(array.get(1))) {
            return array.get(1).textValue();
        }
        if ("namespaced".equals(head) && array.size() == 3
                && isText(array.get(1)) && isText(array.get(2))) {
            return array.get(1).textValue() + "." + array.get(2).textValue();
        }
        return null;
    }

    private static String encodeLookupKey(List<String> parts) {
        try {
            return MAPPER.writeValueAsString(parts);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to encode function tool lookup key", e);
        }
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.get(field);
        return value != null && value.isTextual() && !value.textValue().isEmpty()
                ? value.textValue()
                : null;
    }

    private static boolean isText(JsonNode node) {
        return node != null && node.isTextual() && !node.textValue().isEmpty();
    }

    private static boolean isFunctionCall(JsonNode rawItem) {
        return rawItem != null && "function_call".equals(text(rawItem, "type"));
    }

    private static String callId(ModelItem rawItem) {
        return ToolInvocationFingerprint.getToolInvocationCallId(rawItem.toJson());
    }


}




