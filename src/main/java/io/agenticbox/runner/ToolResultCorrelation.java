package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import io.agenticbox.utils.ToolSearch;
import java.util.List;

/**
 * Pairs tool calls with their results. Mirrors {@code runner/toolResultCorrelation.ts}.
 *
 * <p>The correlation is {@code {resultType, id}}: the protocol type of the result item plus the
 * call/request identity. {@code program}, function, computer, shell and apply-patch calls pair by
 * {@code callId}; client-side tool search pairs by its search match key; hosted MCP approvals pair
 * by request ID and are represented by two {@code hosted_tool_call} items.</p>
 */
public final class ToolResultCorrelation {

    public static final String PROGRAM_OUTPUT = "program_output";
    public static final String FUNCTION_CALL_RESULT = "function_call_result";
    public static final String COMPUTER_CALL_RESULT = "computer_call_result";
    public static final String SHELL_CALL_OUTPUT = "shell_call_output";
    public static final String APPLY_PATCH_CALL_OUTPUT = "apply_patch_call_output";
    public static final String TOOL_SEARCH_OUTPUT = "tool_search_output";
    public static final String HOSTED_MCP_APPROVAL_REQUEST = "mcp_approval_request";
    public static final String HOSTED_MCP_APPROVAL_RESPONSE = "mcp_approval_response";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Mirrors {@code SIMPLE_TOOL_RESULT_TYPES}. */
    private static final java.util.Set<String> SIMPLE_RESULT_TYPES = java.util.Set.of(
            PROGRAM_OUTPUT, FUNCTION_CALL_RESULT, COMPUTER_CALL_RESULT, SHELL_CALL_OUTPUT,
            APPLY_PATCH_CALL_OUTPUT);

    private ToolResultCorrelation() {
    }

    /** A tool call or result paired with the result type it produces or satisfies. */
    public record Correlation(String resultType, String id) {
    }

    /** Mirrors {@code SIMPLE_TOOL_RESULT_TYPE_BY_CALL_TYPE}. */
    private static String simpleResultTypeForCallType(String type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case "program" -> PROGRAM_OUTPUT;
            case "function_call" -> FUNCTION_CALL_RESULT;
            case "computer_call" -> COMPUTER_CALL_RESULT;
            case "shell_call" -> SHELL_CALL_OUTPUT;
            case "apply_patch_call" -> APPLY_PATCH_CALL_OUTPUT;
            default -> null;
        };
    }

    /** Mirrors {@code getSimpleToolResultTypeForCall}. */
    public static String getSimpleToolResultTypeForCall(String type) {
        return simpleResultTypeForCallType(type);
    }

    /** Mirrors {@code isSimpleToolResultType}. */
    public static boolean isSimpleToolResultType(String type) {
        return type != null && SIMPLE_RESULT_TYPES.contains(type);
    }

    /** Mirrors {@code getToolResultCorrelationForCall}. */
    public static Correlation getToolResultCorrelationForCall(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        String type = text(item, "type");
        if ("tool_search_call".equals(type)) {
            if ("server".equals(ToolSearch.getToolSearchExecution(item))) {
                return null;
            }
            return createCorrelation(TOOL_SEARCH_OUTPUT, ToolSearch.getToolSearchMatchKey(item));
        }
        String callId = text(item, "callId");
        String resultType = getSimpleToolResultTypeForCall(type);
        if (resultType != null) {
            return createCorrelation(resultType, callId);
        }
        if (!"hosted_tool_call".equals(type)) {
            return null;
        }
        JsonNode providerData = item.get("providerData");
        if (providerData == null || !providerData.isObject()) {
            return null;
        }
        String name = text(item, "name");
        if (!HOSTED_MCP_APPROVAL_REQUEST.equals(name)
                && !HOSTED_MCP_APPROVAL_REQUEST.equals(text(providerData, "type"))) {
            return null;
        }
        String id = text(providerData, "id");
        return createCorrelation(HOSTED_MCP_APPROVAL_RESPONSE, id != null ? id : text(item, "id"));
    }

    /** Mirrors {@code getToolResultCorrelationForResult}. */
    public static Correlation getToolResultCorrelationForResult(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        String type = text(item, "type");
        if (TOOL_SEARCH_OUTPUT.equals(type)) {
            if ("server".equals(ToolSearch.getToolSearchExecution(item))) {
                return null;
            }
            return createCorrelation(TOOL_SEARCH_OUTPUT,
                    ToolSearch.getToolSearchProviderCallId(item));
        }
        if (isSimpleToolResultType(type)) {
            return createCorrelation(type, text(item, "callId"));
        }
        if (!"hosted_tool_call".equals(type)
                || !HOSTED_MCP_APPROVAL_RESPONSE.equals(text(item, "name"))) {
            return null;
        }
        JsonNode providerData = item.get("providerData");
        if (providerData == null || !providerData.isObject()) {
            return null;
        }
        String requestId = text(providerData, "approval_request_id");
        return requestId != null ? createCorrelation(HOSTED_MCP_APPROVAL_RESPONSE, requestId) : null;
    }

    /** Mirrors {@code getToolResultCorrelationKey}: {@code JSON.stringify([type, id])}. */
    public static String getToolResultCorrelationKey(Correlation correlation) {
        ArrayNode key = MAPPER.createArrayNode();
        key.add(correlation.resultType());
        key.add(correlation.id());
        return key.toString();
    }

    /**
     * Mirrors {@code getLocalCompactionPairKey}: only the local tool families whose approval pauses
     * carry a compaction identity of their own.
     */
    public static String getLocalCompactionPairKey(JsonNode item) {
        Correlation correlation = getToolResultCorrelationForCall(item);
        if (correlation == null) {
            correlation = getToolResultCorrelationForResult(item);
        }
        if (correlation == null) {
            return null;
        }
        return switch (correlation.resultType()) {
            case COMPUTER_CALL_RESULT, SHELL_CALL_OUTPUT, APPLY_PATCH_CALL_OUTPUT ->
                    getToolResultCorrelationKey(correlation);
            default -> null;
        };
    }

    private static Correlation createCorrelation(String resultType, String id) {
        return id != null ? new Correlation(resultType, id) : null;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.textValue() : null;
    }
}
