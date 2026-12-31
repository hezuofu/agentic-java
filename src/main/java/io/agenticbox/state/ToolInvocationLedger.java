package io.agenticbox.state;

import io.agenticbox.error.ModelBehaviorException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The per-run record of which canonical tool invocations have been seen and completed, mirroring
 * {@code RunState._preflightToolInvocation}, {@code _observeToolInvocation} and the bookkeeping half
 * of {@code _commitToolInvocations} in {@code runState.ts}.
 *
 * <p>This is the guard that keeps a resumed run from executing the same call twice, or from silently
 * executing a different body under a reused call id. Three states are tracked per agent:
 * <ul>
 *   <li><b>observed</b> — the invocation started, so its fingerprint is now pinned to that call id;</li>
 *   <li><b>completed</b> — its output was committed, so re-running it would duplicate a side effect;</li>
 *   <li><b>ambiguous</b> — restored history could not tell which invocation a call id meant, so it may
 *       not run at all.</li>
 * </ul>
 * Fingerprints come from {@link io.agenticbox.tool.invocation.ToolInvocationFingerprint}.</p>
 */
public final class ToolInvocationLedger {

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();


    private final Map<String, Map<String, String>> observed = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> completed = new LinkedHashMap<>();
    private final Map<String, Set<String>> ambiguous = new LinkedHashMap<>();
    /** The call item plus the output that committed it, mirroring {@code _completedToolInvocationEvidence}. */
    private final Map<String, Map<String, java.util.List<io.agenticbox.Model.Item>>> evidence =
            new LinkedHashMap<>();

    /** Whether the exact invocation already committed an output, so a local tool must not run. */
    public boolean observe(String agent, String callId, String fingerprint) {
        boolean alreadyCompleted = preflight(agent, callId, fingerprint);
        if (!alreadyCompleted) {
            observedFor(agent).put(callId, fingerprint);
        }
        return alreadyCompleted;
    }

    /**
     * The validation half of {@link #observe}: reports whether the invocation already completed
     * without recording that it started.
     *
     * @throws ModelBehaviorException when the call id is ambiguous, already completed under another
     *     invocation, or was already started under another invocation in this run
     */
    public boolean preflight(String agent, String callId, String fingerprint) {
        Set<String> ambiguousCallIds = ambiguous.get(agent);
        if (ambiguousCallIds != null && ambiguousCallIds.contains(callId)) {
            throw new ModelBehaviorException("Tool call ID " + callId
                    + " has ambiguous invocation history and cannot be executed safely.");
        }
        String committed = completedFor(agent).get(callId);
        if (committed != null) {
            if (!committed.equals(fingerprint)) {
                throw new ModelBehaviorException("Tool call ID " + callId
                        + " was reused for a different invocation after its output was committed.");
            }
            return true;
        }
        String started = observedFor(agent).get(callId);
        if (started != null && !started.equals(fingerprint)) {
            throw new ModelBehaviorException("Tool call ID " + callId
                    + " was reused for different tool invocations in the same run.");
        }
        return false;
    }

    /**
     * Commits the invocation whose output was just added to history. Mirrors the tail of
     * {@code _commitToolInvocations}: only an observed invocation can commit, and it commits the
     * fingerprint that was pinned when it started, not one supplied later.
     *
     * @return the committed fingerprint, or empty when the invocation was never observed
     */
    public Optional<String> complete(String agent, String callId) {
        String fingerprint = observedFor(agent).get(callId);
        if (fingerprint == null) return Optional.empty();
        completedFor(agent).put(callId, fingerprint);
        return Optional.of(fingerprint);
    }

    /**
     * Records a completed invocation directly, for a history restore that already knows both the call
     * id and its fingerprint.
     */
    public void restoreCompleted(String agent, String callId, String fingerprint) {
        completedFor(agent).put(callId, fingerprint);
    }

    /** Marks a call id whose restored history could not pin one invocation. */
    public void markAmbiguous(String agent, String callId) {
        ambiguous.computeIfAbsent(agent, key -> new LinkedHashSet<>()).add(callId);
    }

    /**
     * Records the items that prove a completion: the call item and the output it produced, mirroring
     * {@code _completedToolInvocationEvidence}. A replay can then hand back exactly what the tool
     * answered even when later history filtering removed it.
     */
    public void recordEvidence(String agent, String callId,
                               java.util.List<io.agenticbox.Model.Item> items) {
        if (items == null || items.isEmpty()) return;
        evidence.computeIfAbsent(agent, key -> new LinkedHashMap<>()).put(callId, java.util.List.copyOf(items));
    }

    /** The recorded evidence items for one committed call id, empty when none were kept. */
    public java.util.List<io.agenticbox.Model.Item> evidenceFor(String agent, String callId) {
        var forAgent = evidence.get(agent);
        var items = forAgent == null ? null : forAgent.get(callId);
        return items == null ? java.util.List.of() : items;
    }

    /** The fingerprint that completed this call id, if any. */
    public Optional<String> completedFingerprint(String agent, String callId) {
        return Optional.ofNullable(completedFor(agent).get(callId));
    }

    /** The fingerprint this call id started under, if any. */
    public Optional<String> observedFingerprint(String agent, String callId) {
        return Optional.ofNullable(observedFor(agent).get(callId));
    }

    /** Whether restored history left this call id ambiguous. */
    public boolean isAmbiguous(String agent, String callId) {
        Set<String> callIds = ambiguous.get(agent);
        return callIds != null && callIds.contains(callId);
    }

    /** The committed fingerprints for one agent, in call-id insertion order. */
    public Map<String, String> completedFor(String agent) {
        return completed.computeIfAbsent(agent, key -> new LinkedHashMap<>());
    }

    /** The observed fingerprints for one agent, in call-id insertion order. */
    public Map<String, String> observedFor(String agent) {
        return observed.computeIfAbsent(agent, key -> new LinkedHashMap<>());
    }

    /** The ambiguous call ids for one agent. */
    public Set<String> ambiguousFor(String agent) {
        return ambiguous.computeIfAbsent(agent, key -> new LinkedHashSet<>());
    }

    /** Every agent's committed fingerprints, as a read-only view for state restore. */
    public Map<String, Map<String, String>> completedForAll() {
        return java.util.Collections.unmodifiableMap(completed);
    }

    /**
     * Drops everything recorded for one agent, mirroring the reference resetting an agent's
     * bookkeeping when its nested run ends. Other agents are untouched.
     */
    public void clear(String agent) {
        observed.remove(agent);
        completed.remove(agent);
        ambiguous.remove(agent);
        evidence.remove(agent);
    }

    /** Whether anything at all has been recorded, used to decide whether a checkpoint carries it. */
    public boolean isEmpty() {
        return completed.isEmpty() && observed.isEmpty() && ambiguous.isEmpty();
    }

    /**
     * Serialises the completed fingerprints for durable run state, mirroring
     * {@code serializeAgentInvocationRecords}: one entry per agent that has any, in insertion order.
     * Only fingerprints travel — the evidence items themselves are rebuilt from the checkpoint's own
     * generated items on restore.
     */
    public com.fasterxml.jackson.databind.node.ArrayNode completedToJson() {
        var array = MAPPER.createArrayNode();
        for (var entry : completed.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            var node = array.addObject();
            node.put("agentIdentity", entry.getKey());
            var invocations = node.putObject("invocations");
            for (var invocation : entry.getValue().entrySet()) {
                invocations.put(invocation.getKey(), invocation.getValue());
            }
        }
        return array;
    }

    /** Serialises the ambiguous call ids, mirroring {@code serializeAgentCallIdSets}. */
    public com.fasterxml.jackson.databind.node.ArrayNode ambiguousToJson() {
        var array = MAPPER.createArrayNode();
        for (var entry : ambiguous.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            var node = array.addObject();
            node.put("agentIdentity", entry.getKey());
            var callIds = node.putArray("callIds");
            entry.getValue().stream().sorted().forEach(callIds::add);
        }
        return array;
    }

    /**
     * Restores completed fingerprints from durable run state, mirroring
     * {@code deserializeAgentInvocationRecords}: an entry for an agent this run does not know, or a
     * second entry for the same agent, means the checkpoint does not belong to this agent graph.
     *
     * @param knownAgents the agent identities this run may restore, by agent name
     * @throws io.agenticbox.error.UserError when an entry cannot be attributed
     */
    public void restoreCompletedFromJson(com.fasterxml.jackson.databind.JsonNode records,
                                         Set<String> knownAgents) {
        if (records == null || !records.isArray()) return;
        Set<String> seen = new LinkedHashSet<>();
        for (var record : records) {
            String agent = text(record, "agentIdentity");
            if (agent == null || !knownAgents.contains(agent) || !seen.add(agent)) {
                throw new io.agenticbox.error.UserError(
                        "RunState contains invalid completed tool invocation ownership for the current agent graph.");
            }
            var invocations = record.get("invocations");
            if (invocations == null || !invocations.isObject()) {
                throw new io.agenticbox.error.UserError(
                        "RunState contains invalid completed tool invocation ownership for the current agent graph.");
            }
            var target = completedFor(agent);
            invocations.fields().forEachRemaining(entry ->
                    target.put(entry.getKey(), entry.getValue().asText()));
        }
    }

    /** Restores ambiguous call ids, mirroring {@code deserializeAgentCallIdSets}. */
    public void restoreAmbiguousFromJson(com.fasterxml.jackson.databind.JsonNode records,
                                         Set<String> knownAgents) {
        if (records == null || !records.isArray()) return;
        Set<String> seen = new LinkedHashSet<>();
        for (var record : records) {
            String agent = text(record, "agentIdentity");
            if (agent == null || !knownAgents.contains(agent) || !seen.add(agent)) {
                throw new io.agenticbox.error.UserError(
                        "RunState contains invalid ambiguous tool invocation ownership for the current agent graph.");
            }
            var callIds = record.get("callIds");
            if (callIds == null || !callIds.isArray()) {
                throw new io.agenticbox.error.UserError(
                        "RunState contains invalid ambiguous tool invocation ownership for the current agent graph.");
            }
            for (var callId : callIds) {
                if (callId != null && callId.isTextual()) markAmbiguous(agent, callId.asText());
            }
        }
    }

    private static String text(com.fasterxml.jackson.databind.JsonNode node, String field) {
        var value = node == null ? null : node.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }
}
