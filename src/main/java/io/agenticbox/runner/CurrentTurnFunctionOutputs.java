package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import io.agenticbox.state.ToolInvocationLedger;
import io.agenticbox.tool.invocation.ToolInvocationFingerprint;
import io.agenticbox.utils.ToolIdentity;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the function results this model response actually committed, mirroring
 * {@code getCurrentTurnFunctionOutputs}, {@code interruptedCallbackOutputs} and
 * {@code completedToolMayStopResume} in {@code runner/currentTurnFunctionOutputs.ts}.
 *
 * <p>The runner appends messages and approval decisions after the calls a response issued, so "this
 * turn's outputs" cannot be "every result in history": the search walks back to the request boundary
 * of the latest response, keeps only matching function results, and then re-validates their order
 * against both the invocation ledger's completion fingerprints and the model's own call order. Any
 * disagreement yields no authoritative outputs at all, which is what keeps a resumed run from
 * treating a stale result as the answer to a call it never made.</p>
 */
public final class CurrentTurnFunctionOutputs {

    /** One routed handoff call, used to detect a handoff that has not been preflighted yet. */
    public record HandoffCall(Model.Item call, String handoffToolName) {
    }

    /**
     * What the last model response routed: every run item it produced, the function calls it asked
     * for, the calls whose tool was missing, and its handoff calls.
     */
    public record Routing(List<Model.Item> newItems, List<Model.Item> functionCalls,
                          List<Model.Item> missingCalls, List<HandoffCall> handoffs) {
        public Routing {
            newItems = newItems == null ? List.of() : List.copyOf(newItems);
            functionCalls = functionCalls == null ? List.of() : List.copyOf(functionCalls);
            missingCalls = missingCalls == null ? List.of() : List.copyOf(missingCalls);
            handoffs = handoffs == null ? List.of() : List.copyOf(handoffs);
        }
    }

    private CurrentTurnFunctionOutputs() {
    }

    /**
     * Mirrors {@code getCurrentTurnFunctionOutputs}: call id to committed result item, in generated
     * call order, or an empty map when the evidence does not corroborate itself.
     */
    public static Map<String, Model.Item> current(List<Model.Item> generatedItems,
                                                  Routing routing,
                                                  ToolInvocationLedger ledger,
                                                  String agent,
                                                  List<Model.Item> lastResponseOutput) {
        Map<String, Model.Item> outputs = new LinkedHashMap<>();
        if (routing == null || generatedItems == null || ledger == null) return outputs;

        Set<String> requests = new LinkedHashSet<>();
        for (Model.Item item : routing.newItems()) {
            String key = requestKey(item);
            if (key != null) requests.add(key);
        }

        LinkedHashSet<Model.Item> currentOutputs = new LinkedHashSet<>();
        boolean boundaryFound = false;
        for (int index = generatedItems.size() - 1; index >= 0; index--) {
            Model.Item item = generatedItems.get(index);
            JsonNode node = ItemBridge.protocolJson(item);
            if ("function_call_result".equals(text(node, "type"))) {
                currentOutputs.add(item);
                continue;
            }
            String key = requestKey(item);
            if (key != null && requests.contains(key)) {
                boundaryFound = true;
                break;
            }
        }
        if (!boundaryFound || currentOutputs.isEmpty()) return outputs;

        Map<String, Model.Item> routedCalls = new LinkedHashMap<>();
        for (Model.Item call : routing.functionCalls()) {
            String callId = text(ItemBridge.protocolJson(call), "callId");
            if (callId != null) routedCalls.put(callId, call);
        }
        Set<String> missing = new LinkedHashSet<>();
        for (Model.Item call : routing.missingCalls()) {
            String callId = text(ItemBridge.protocolJson(call), "callId");
            if (callId != null) missing.add(callId);
        }

        // Generated call items keep the request order even when approvals finish in reverse, so this
        // loop — not the order results were appended in — is the authoritative order.
        for (Model.Item callItem : generatedItems) {
            JsonNode call = ItemBridge.protocolJson(callItem);
            if (!"function_call".equals(text(call, "type"))) continue;
            String callId = text(call, "callId");
            if (callId == null) continue;
            String fingerprint = ledger.completedFingerprint(agent, callId).orElse(null);
            if (fingerprint == null) continue;
            String toolKey = ToolInvocationFingerprint.getToolInvocationNameFromFingerprint(fingerprint);
            if (toolKey == null) continue;
            Model.Item result = resultFor(callId, currentOutputs);
            if (result == null) continue;
            if (!fingerprint.equals(
                    ToolInvocationFingerprint.getToolInvocationFingerprint(toolKey, call))) {
                continue;
            }
            Model.Item routedCall = routedCalls.get(callId);
            // A missing-tool error is emitted by a separate executor: an omitted or changed routed
            // call cannot make a later result authoritative in a restored checkpoint.
            if (routedCall == null && missing.contains(callId) && !hasExecutionStatus(result)) {
                continue;
            }
            if (routedCall == null || !fingerprint.equals(fingerprintOf(toolKey, routedCall))) {
                return new LinkedHashMap<>();
            }
            outputs.put(callId, result);
        }

        List<String> generatedOrder = new ArrayList<>(outputs.keySet());
        LinkedHashSet<String> modelOrder = new LinkedHashSet<>();
        for (Model.Item item : lastResponseOutput == null ? List.<Model.Item>of() : lastResponseOutput) {
            JsonNode node = ItemBridge.protocolJson(item);
            if (!"function_call".equals(text(node, "type"))) continue;
            String callId = text(node, "callId");
            if (callId != null && outputs.containsKey(callId)) modelOrder.add(callId);
        }
        if (!new ArrayList<>(modelOrder).equals(generatedOrder)) {
            // The model response must corroborate the generated order across a saved checkpoint.
            outputs.clear();
        }
        return outputs;
    }

    /**
     * The outputs a stopping tool-use behaviour may treat as final: a program-owned result belongs to
     * its program, and an incomplete direct result keeps the whole batch from ending the run.
     */
    public static Map<String, Model.Item> finalizable(List<Model.Item> generatedItems, Routing routing,
                                                      ToolInvocationLedger ledger, String agent,
                                                      List<Model.Item> lastResponseOutput) {
        Map<String, Model.Item> outputs = current(generatedItems, routing, ledger, agent,
                lastResponseOutput);
        for (Map.Entry<String, Model.Item> entry : new ArrayList<>(outputs.entrySet())) {
            JsonNode node = ItemBridge.protocolJson(entry.getValue());
            if (isProgramOwned(node)) {
                outputs.remove(entry.getKey());
            } else if ("function_call_result".equals(text(node, "type"))
                    && "incomplete".equals(text(node, "status"))) {
                outputs.clear();
                break;
            }
        }
        return outputs;
    }

    /**
     * Mirrors {@code interruptedCallbackOutputs}: only an interruption step under a {@code function}
     * tool-use behaviour with no handoff still waiting to be preflighted can treat current outputs as
     * final.
     */
    public static Map<String, Model.Item> interruptedCallbackOutputs(boolean interruptionStep,
                                                                     boolean functionToolUseBehavior,
                                                                     Routing routing,
                                                                     List<Model.Item> generatedItems,
                                                                     ToolInvocationLedger ledger,
                                                                     String agent,
                                                                     List<Model.Item> lastResponseOutput) {
        if (!interruptionStep || !functionToolUseBehavior) return new LinkedHashMap<>();
        if (hasPendingHandoff(routing, ledger, agent)) return new LinkedHashMap<>();
        return finalizable(generatedItems, routing, ledger, agent, lastResponseOutput);
    }

    /**
     * Mirrors {@code completedToolMayStopResume}: a starting name may stop the run early only when one
     * of its own committed results is finalizable and no handoff is still pending.
     */
    public static boolean completedToolMayStopResume(List<String> startingToolNames, Routing routing,
                                                     List<Model.Item> generatedItems,
                                                     ToolInvocationLedger ledger, String agent,
                                                     List<Model.Item> lastResponseOutput) {
        if (routing == null) return false;
        if (hasPendingHandoff(routing, ledger, agent)) return false;
        Map<String, Model.Item> outputs = finalizable(generatedItems, routing, ledger, agent,
                lastResponseOutput);
        if (outputs.isEmpty()) return false;
        List<String> names = startingToolNames == null ? List.of() : startingToolNames;
        for (Model.Item call : routing.functionCalls()) {
            JsonNode node = ItemBridge.protocolJson(call);
            String callId = text(node, "callId");
            if (callId == null || !outputs.containsKey(callId)) continue;
            if (matchesAnyName(node, names)) return true;
        }
        return false;
    }

    private static boolean hasPendingHandoff(Routing routing, ToolInvocationLedger ledger, String agent) {
        if (routing == null) return false;
        for (HandoffCall handoff : routing.handoffs()) {
            JsonNode node = ItemBridge.protocolJson(handoff.call());
            String callId = text(node, "callId");
            if (callId == null) continue;
            boolean preflighted = ledger.preflight(agent, callId,
                    fingerprintOf(ToolInvocationFingerprint.getHandoffToolInvocationName(
                            handoff.handoffToolName()), handoff.call()));
            if (!preflighted) return true;
        }
        return false;
    }

    private static String fingerprintOf(String toolName, Model.Item call) {
        return ToolInvocationFingerprint.getToolInvocationFingerprint(toolName,
                ItemBridge.protocolJson(call));
    }

    private static boolean matchesAnyName(JsonNode call, List<String> names) {
        String name = text(call, "name");
        String namespace = text(call, "namespace");
        for (String candidate : names) {
            if (ToolIdentity.matchesFunctionToolName(name, namespace, candidate)) return true;
        }
        return false;
    }

    /** The request key of one item, mirroring {@code responseRequestKey}. */
    private static String requestKey(Model.Item item) {
        if (item == null) return null;
        JsonNode node = ItemBridge.protocolJson(item);
        var correlation = ToolResultCorrelation.getToolResultCorrelationForCall(node);
        if (correlation == null) correlation = ToolResultCorrelation.getToolResultCorrelationForResult(node);
        if (correlation == null) return null;
        return text(node, "type") + ":" + ToolResultCorrelation.getToolResultCorrelationKey(correlation);
    }

    /** The committed result that answers {@code callId}, matched by its own correlation key. */
    private static Model.Item resultFor(String callId, Set<Model.Item> currentOutputs) {
        String expected = ToolResultCorrelation.getToolResultCorrelationKey(
                new ToolResultCorrelation.Correlation(ToolResultCorrelation.FUNCTION_CALL_RESULT, callId));
        for (Model.Item item : currentOutputs) {
            var correlation = ToolResultCorrelation.getToolResultCorrelationForResult(
                    ItemBridge.protocolJson(item));
            if (correlation != null
                    && expected.equals(ToolResultCorrelation.getToolResultCorrelationKey(correlation))) {
                return item;
            }
        }
        return null;
    }

    private static boolean isProgramOwned(JsonNode result) {
        JsonNode caller = result.get("caller");
        return caller != null && caller.isObject() && "program".equals(text(caller, "type"));
    }

    /**
     * Whether the result carries an execution status. The reference keeps this on the run item; this
     * port has no run-item layer, so it reads the optional {@code executionStatus} field the run state
     * persists on such items and treats its absence as "no execution evidence".
     */
    private static boolean hasExecutionStatus(Model.Item result) {
        JsonNode node = result == null ? null : result.data();
        return node != null && node.hasNonNull("executionStatus");
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || !value.isTextual() ? null : value.asText();
    }
}
