package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import io.agenticbox.utils.ToolSearch;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Chooses which tool effects of a blocked turn may be replayed, mirroring
 * {@code selectRunItemIndexesForBlockedOutput} and {@code hasBlockedOutputExecutionEffect} from
 * {@code runner/blockedOutputPersistence.ts}.
 *
 * <p>When an assistant's final output fails its guardrail, the conversation still has to keep the
 * effects that already happened — a tool call and its result — so a resumed turn does not run them
 * again, while the rejected output itself is not persisted. Only terminal, uniquely paired effects
 * qualify: an unanswered call or a result whose provider never finished is dropped.</p>
 */
public final class BlockedOutputSelection {
    /** Hosted tool types whose calls are replayed as a unit rather than paired with a result. */
    private static final Set<String> REPLAY_SAFE_HOSTED_TOOL_TYPES = Set.of(
            "web_search_call", "web_search", "file_search_call", "file_search",
            "image_generation_call", "image_generation", "code_interpreter_call",
            "code_interpreter", "mcp_call", "mcp_list_tools");

    private static final Set<String> CALL_TYPES = Set.of(
            "program", "function_call", "shell_call", "computer_call", "apply_patch_call");

    /** Result types whose local execution provenance is authoritative for replay. */
    private static final Set<String> LOCAL_EXECUTION_RESULT_TYPES = Set.of(
            "function_call_result", "shell_call_output", "computer_call_result",
            "apply_patch_call_output");

    private BlockedOutputSelection() {
    }

    /** Mirrors {@code selectRunItemIndexesForBlockedOutput}: ascending indexes to retain. */
    public static List<Integer> selectRunItemIndexesForBlockedOutput(List<Model.Item> items,
                                                                    int unpersistedStartIndex) {
        if (items == null || items.isEmpty()) return List.of();
        var protocols = new ArrayList<JsonNode>(items.size());
        for (var item : items) protocols.add(ItemBridge.protocolJson(item));

        var pairs = new LinkedHashMap<String, Pair>();
        var standalone = new ArrayList<Member>();
        var programOwners = new LinkedHashMap<String, List<Integer>>();

        for (int index = 0; index < protocols.size(); index++) {
            var protocol = protocols.get(index);
            if (isReplaySafeTerminalHostedToolCall(protocol)) {
                standalone.add(new Member(index, programCallerId(protocol)));
                continue;
            }
            var record = classify(protocol);
            if (record == null) continue;
            var pair = pairs.computeIfAbsent(record.key(), key -> new Pair());
            if (!record.terminal()
                    || (pair.kind != null && !pair.kind.equals(record.kind()))) {
                pair.valid = false;
                continue;
            }
            pair.kind = record.kind();
            if (record.programOwnerId() != null && "tool".equals(record.kind())) {
                programOwners.computeIfAbsent(record.programOwnerId(), key -> new ArrayList<>())
                        .add(index);
            }
            if (record.result()) {
                pair.results.add(new Member(index, record.programCallerId(), record.committed()));
            } else {
                pair.calls.add(new Member(index, record.programCallerId()));
            }
        }

        var retained = new LinkedHashSet<Integer>();
        var retainedCalls = new LinkedHashSet<Integer>();
        var directlyRetainedCalls = new LinkedHashSet<Integer>();
        var retainedResultByCall = new LinkedHashMap<Integer, Integer>();
        var programOwnerByCall = new LinkedHashMap<Integer, Integer>();

        for (var pair : pairs.values()) {
            if (!pair.valid || pair.calls.size() != 1 || pair.results.size() != 1) continue;
            var call = pair.calls.get(0);
            var result = pair.results.get(0);
            if (call.index >= result.index) continue;
            if (!java.util.Objects.equals(call.programCallerId, result.programCallerId)) continue;
            // An uncommitted result may only be retained when its call is already durable, otherwise
            // a resume would treat a pending effect as history.
            if (!result.committed && call.index >= unpersistedStartIndex) continue;
            if (retainWithProgramOwner(call, retained, retainedCalls, programOwnerByCall,
                    programOwners)) {
                directlyRetainedCalls.add(call.index);
                retained.add(result.index);
                retainedResultByCall.put(call.index, result.index);
            }
        }

        for (var call : standalone) {
            if (retainWithProgramOwner(call, retained, retainedCalls, programOwnerByCall,
                    programOwners)) {
                directlyRetainedCalls.add(call.index);
            }
        }

        // A call that only exists because tool search loaded it is replayable only when the search
        // output that loaded it is retained as well; otherwise the resumed run would name a tool it
        // never learned about. Dropping the call drops its result with it.
        var searchPairs = collectToolSearchPairs(protocols);
        for (var callIndex : List.copyOf(retainedCalls)) {
            var call = protocols.get(callIndex);
            if (!ToolSearchOutputs.isToolSearchDependentRetainedCall(call)) continue;
            var preceding = new ArrayList<ToolSearchPair>();
            for (var pair : searchPairs) {
                if (pair.outputIndex < callIndex) preceding.add(pair);
            }
            boolean matched = false;
            for (var pair : preceding) {
                if (ToolSearchOutputs.loadsRetainedCall(pair.output, call)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) continue;
            var latestByKey = new LinkedHashMap<String, ToolSearchPair>();
            var additive = new ArrayList<ToolSearchPair>();
            for (var pair : preceding) {
                if (pair.replacementKey == null) {
                    additive.add(pair);
                } else {
                    latestByKey.put(pair.replacementKey, pair);
                }
            }
            var candidates = new ArrayList<ToolSearchPair>(latestByKey.values());
            candidates.addAll(additive);
            ToolSearchPair supplier = null;
            for (var candidate : candidates) {
                if (!candidate.valid || candidate.callIndex == null) continue;
                if (!ToolSearchOutputs.loadsRetainedCall(candidate.output, call)) continue;
                if (supplier == null || candidate.outputIndex > supplier.outputIndex) {
                    supplier = candidate;
                }
            }
            if (supplier == null) {
                retained.remove(callIndex);
                retainedCalls.remove(callIndex);
                directlyRetainedCalls.remove(callIndex);
                var resultIndex = retainedResultByCall.get(callIndex);
                if (resultIndex != null) retained.remove(resultIndex);
                continue;
            }
            retained.add(supplier.callIndex);
            retained.add(supplier.outputIndex);
            retainedCalls.add(supplier.callIndex);
        }

        // A reasoning item is kept only when the very next non-reasoning item is a retained call, so
        // the transcript keeps the rationale that produced the effect and nothing else.
        for (int index = protocols.size() - 1; index >= 0; index--) {
            if (!"reasoning_item".equals(typeOf(protocols.get(index)))) continue;
            for (int next = index + 1; next < protocols.size(); next++) {
                if ("reasoning_item".equals(typeOf(protocols.get(next)))) continue;
                if (retainedCalls.contains(next)) retained.add(index);
                break;
            }
        }

        var neededOwners = new LinkedHashSet<Integer>();
        for (var entry : programOwnerByCall.entrySet()) {
            if (retainedCalls.contains(entry.getKey())) neededOwners.add(entry.getValue());
        }
        for (var owner : List.copyOf(programOwnerByCall.values())) {
            if (!directlyRetainedCalls.contains(owner) && !neededOwners.contains(owner)) {
                retained.remove(owner);
                retainedCalls.remove(owner);
            }
        }

        var result = new ArrayList<Integer>();
        for (var index : retained) {
            if (index >= unpersistedStartIndex) result.add(index);
        }
        result.sort(Integer::compareTo);
        return List.copyOf(result);
    }

    /**
     * Mirrors {@code hasBlockedOutputExecutionEffect}: a blocked turn still has effects to replay
     * when any index survives selection, or when an executed result sits past the persisted mark.
     */
    public static boolean hasBlockedOutputExecutionEffect(List<Model.Item> items,
                                                          int unpersistedStartIndex) {
        if (items == null || items.isEmpty()) return false;
        if (!selectRunItemIndexesForBlockedOutput(items, unpersistedStartIndex).isEmpty()) return true;
        int start = Math.max(0, Math.min(unpersistedStartIndex, items.size()));
        for (int index = start; index < items.size(); index++) {
            var protocol = ItemBridge.protocolJson(items.get(index));
            if ("function_call_result".equals(typeOf(protocol)) && executed(protocol)) return true;
        }
        return false;
    }

    /**
     * Mirrors {@code collectBlockedToolSearchPairs}: a tool search call is paired with the output it
     * produced, either by the provider's call id or by arrival order within the same execution mode.
     * Server-side searches additionally require a completed call before their output counts.
     */
    private static List<ToolSearchPair> collectToolSearchPairs(List<JsonNode> protocols) {
        var latestByKey = new LinkedHashMap<String, Occurrence>();
        var pendingClient = new ArrayList<Occurrence>();
        var pendingServer = new ArrayList<Occurrence>();
        var pairs = new ArrayList<ToolSearchPair>();
        for (int index = 0; index < protocols.size(); index++) {
            var protocol = protocols.get(index);
            if ("tool_search_call".equals(typeOf(protocol))) {
                var key = ToolSearch.getToolSearchMatchKey(protocol);
                if (key == null) continue;
                boolean server = "server".equals(ToolSearch.getToolSearchExecution(protocol));
                var occurrence = new Occurrence(index, protocol);
                latestByKey.put((server ? "server:" : "client:") + key, occurrence);
                (server ? pendingServer : pendingClient).add(occurrence);
                continue;
            }
            if (!"tool_search_output".equals(typeOf(protocol))) continue;
            boolean server = "server".equals(ToolSearch.getToolSearchExecution(protocol));
            var pending = server ? pendingServer : pendingClient;
            var explicitKey = ToolSearch.getToolSearchProviderCallId(protocol);
            Occurrence occurrence = null;
            if (explicitKey != null) {
                occurrence = latestByKey.get((server ? "server:" : "client:") + explicitKey);
                if (occurrence != null) pending.remove(occurrence);
            } else if (!pending.isEmpty()) {
                occurrence = pending.remove(0);
            }
            boolean valid = occurrence != null
                    && "completed".equals(text(protocol, "status"))
                    && (!server || "completed".equals(text(occurrence.call, "status")));
            pairs.add(new ToolSearchPair(occurrence == null ? null : occurrence.index, index,
                    protocol, ToolSearch.getToolSearchOutputReplacementKey(protocol), valid));
        }
        return pairs;
    }

    private record Occurrence(int index, JsonNode call) {
    }

    private record ToolSearchPair(Integer callIndex, int outputIndex, JsonNode output,
                                  String replacementKey, boolean valid) {
    }

    private static boolean retainWithProgramOwner(Member call, Set<Integer> retained,
                                                  Set<Integer> retainedCalls,
                                                  Map<Integer, Integer> programOwnerByCall,
                                                  Map<String, List<Integer>> programOwners) {
        if (call.programCallerId != null) {
            var owners = programOwners.getOrDefault(call.programCallerId, List.of());
            if (owners.size() != 1 || owners.get(0) >= call.index) return false;
            retained.add(owners.get(0));
            retainedCalls.add(owners.get(0));
            programOwnerByCall.put(call.index, owners.get(0));
        }
        retained.add(call.index);
        retainedCalls.add(call.index);
        return true;
    }

    private static Record classify(JsonNode protocol) {
        String type = typeOf(protocol);
        if (type == null || type.isEmpty()) return null;
        boolean result;
        boolean terminal;
        if (CALL_TYPES.contains(type)) {
            result = false;
            // A locally executed call may keep an in-progress provider status; the matching result's
            // provenance is the authoritative side-effect boundary.
            terminal = true;
        } else if ("function_call_result".equals(type) || "program_output".equals(type)) {
            result = true;
            terminal = "completed".equals(text(protocol, "status"));
        } else if ("computer_call_result".equals(type)) {
            result = true;
            var providerStatus = providerStatus(protocol);
            terminal = providerStatus == null || "completed".equals(providerStatus);
        } else if ("shell_call_output".equals(type)) {
            result = true;
            terminal = onlyCompleted(text(protocol, "status"), providerStatus(protocol), true);
        } else if ("apply_patch_call_output".equals(type)) {
            result = true;
            String status = text(protocol, "status");
            terminal = "completed".equals(status) || "failed".equals(status);
        } else {
            return null;
        }
        var correlation = result
                ? ToolResultCorrelation.getToolResultCorrelationForResult(protocol)
                : ToolResultCorrelation.getToolResultCorrelationForCall(protocol);
        if (correlation == null) return null;
        boolean committed = result && LOCAL_EXECUTION_RESULT_TYPES.contains(type)
                && executed(protocol);
        return new Record(ToolResultCorrelation.getToolResultCorrelationKey(correlation), result,
                terminal, committed, programCallerId(protocol),
                "program".equals(type) ? text(protocol, "callId") : null, "tool");
    }

    /** Mirrors {@code isReplaySafeTerminalHostedToolCall}. */
    private static boolean isReplaySafeTerminalHostedToolCall(JsonNode protocol) {
        if (!"hosted_tool_call".equals(typeOf(protocol))) return false;
        var providerData = protocol.get("providerData");
        String providerStatus = providerData != null && providerData.isObject()
                ? text(providerData, "status") : null;
        String providerType = providerData != null && providerData.isObject()
                ? text(providerData, "type") : null;
        if (!onlyCompleted(text(protocol, "status"), providerStatus, false)) return false;
        if (providerType != null) return REPLAY_SAFE_HOSTED_TOOL_TYPES.contains(providerType);
        return REPLAY_SAFE_HOSTED_TOOL_TYPES.contains(text(protocol, "name"));
    }

    private static boolean onlyCompleted(String itemStatus, String providerStatus,
                                         boolean allowMissing) {
        if (itemStatus == null && providerStatus == null) return allowMissing;
        return (itemStatus == null || "completed".equals(itemStatus))
                && (providerStatus == null || "completed".equals(providerStatus));
    }

    private static boolean executed(JsonNode protocol) {
        String status = text(protocol, "status");
        return "executed".equals(status) || "completed".equals(status);
    }

    private static String providerStatus(JsonNode protocol) {
        var providerData = protocol.get("providerData");
        return providerData != null && providerData.isObject() ? text(providerData, "status") : null;
    }

    /** Mirrors {@code getProgramCallerId}: only a program caller names its owner. */
    private static String programCallerId(JsonNode protocol) {
        var caller = protocol.get("caller");
        if (caller == null || !caller.isObject()) return null;
        if (!"program".equals(text(caller, "type"))) return null;
        return text(caller, "callerId");
    }

    private static String text(JsonNode node, String field) {
        if (node == null) return null;
        var value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static String typeOf(JsonNode node) {
        return text(node, "type");
    }

    private record Record(String key, boolean result, boolean terminal, boolean committed,
                          String programCallerId, String programOwnerId, String kind) {
        // A call and its result share one key; "result" tells the two sides apart.
    }

    private static final class Member {
        private final int index;
        private final String programCallerId;
        private final boolean committed;

        private Member(int index, String programCallerId) {
            this(index, programCallerId, false);
        }

        private Member(int index, String programCallerId, boolean committed) {
            this.index = index;
            this.programCallerId = programCallerId;
            this.committed = committed;
        }
    }

    private static final class Pair {
        private boolean valid = true;
        private String kind;
        private final List<Member> calls = new ArrayList<>();
        private final List<Member> results = new ArrayList<>();
    }
}
