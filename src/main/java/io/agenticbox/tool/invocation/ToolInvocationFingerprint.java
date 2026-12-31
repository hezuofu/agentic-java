package io.agenticbox.tool.invocation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.io.JsonStringEncoder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Canonical tool-invocation fingerprinting, mirroring the TypeScript runner's
 * {@code toolInvocation.ts} (canonical stable-stringify, caller/type/tool-name
 * canonicalization, JSON-number tokenization and handoff tool-name handling).
 *
 * <p>The fingerprint is a compact JSON document whose object keys are always
 * sorted lexicographically while array order is preserved. Numbers inside
 * function-call JSON arguments are re-encoded as token strings so that
 * "unsafe" integers (beyond {@code 2^53}) and signed zero remain
 * distinguishable, exactly like the reference implementation.
 *
 * <p>Values are handled as Jackson {@link JsonNode}s, {@link Map}s, {@link List}s,
 * arrays, primitives and {@code null}. Non-finite numbers and unsupported types are
 * rejected with {@link ToolInvocationException}; exception messages never contain the
 * offending payload.
 */
public final class ToolInvocationFingerprint {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonStringEncoder STRING_ENCODER = JsonStringEncoder.getInstance();

    private static final String JSON_TOKEN_PREFIX = "\u0000openai-agents-json:";

    /** Sentinel for a TS-style {@code undefined} payload (omitted from the fingerprint). */
    private static final Object OMIT = new Object();

    private ToolInvocationFingerprint() {
    }

    /**
     * Computes the canonical fingerprint for a tool invocation.
     *
     * @param toolName  the tool name supplied by the caller (e.g. the tool's own name)
     * @param toolCall  the raw tool-call item (function/shell/computer/apply-patch/hosted)
     * @return the canonical fingerprint JSON string
     */
    public static String getToolInvocationFingerprint(String toolName, JsonNode toolCall) {
        Map<String, Object> fingerprint = new LinkedHashMap<>();
        fingerprint.put("caller", getCanonicalToolCaller(toolCall));
        if (toolCall != null && toolCall.isObject()) {
            JsonNode typeNode = toolCall.get("type");
            if (typeNode != null) {
                if (typeNode.isNull()) {
                    fingerprint.put("type", null);
                } else if (typeNode.isTextual()) {
                    fingerprint.put("type", typeNode.textValue());
                } else {
                    fingerprint.put("type", typeNode);
                }
            }
        }
        fingerprint.put("toolName", canonicalizeToolName(toolName, toolCall));
        Object payload = getInvocationPayload(toolCall);
        if (payload != OMIT) {
            fingerprint.put("payload", payload);
        }
        return stableStringify(fingerprint);
    }

    /** Convenience overload that converts a Java value (Map/List/primitives) to a {@link JsonNode}. */
    public static String getToolInvocationFingerprint(String toolName, Object toolCall) {
        return getToolInvocationFingerprint(toolName, toJsonNode(toolCall));
    }

    /** Mirrors {@code getToolInvocationCallId}; returns null when no string call ID exists. */
    public static String getToolInvocationCallId(JsonNode toolCall) {
        var hostedIdentity = getHostedMcpApprovalRequestIdentity(toolCall);
        if (hostedIdentity != null && isNonEmpty(hostedIdentity.requestId())) {
            return hostedIdentity.requestId();
        }
        if (toolCall == null || !toolCall.isObject()) return null;
        JsonNode callId = toolCall.get("callId");
        if (callId != null && callId.isTextual()) return callId.textValue();
        JsonNode id = toolCall.get("id");
        if (id != null && id.isTextual()) return id.textValue();
        JsonNode providerData = toolCall.get("providerData");
        if (providerData != null && providerData.isObject()) {
            JsonNode providerId = providerData.get("id");
            if (providerId != null && providerId.isTextual()) return providerId.textValue();
            JsonNode itemId = providerData.get("itemId");
            if (itemId != null && itemId.isTextual()) return itemId.textValue();
        }
        return null;
    }

    /** Convenience overload that converts a Java value to JSON before reading its call ID. */
    public static String getToolInvocationCallId(Object toolCall) {
        return getToolInvocationCallId(toJsonNode(toolCall));
    }

    /**
     * Reads the {@code toolName} back out of a previously computed fingerprint, or
     * {@code null} when the fingerprint is malformed or lacks a string tool name.
     */
    public static String getToolInvocationNameFromFingerprint(String fingerprint) {
        if (fingerprint == null) {
            return null;
        }
        try {
            JsonNode value = JSON.readTree(fingerprint);
            if (value == null || !value.isObject()) {
                return null;
            }
            JsonNode toolName = value.get("toolName");
            if (toolName != null && toolName.isTextual()) {
                return toolName.textValue();
            }
            return null;
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    /**
     * The canonical tool name used for a handoff invocation.
     *
     * @return {@code "handoff:" + handoffName}
     */
    public static String getHandoffToolInvocationName(String handoffName) {
        return "handoff:" + handoffName;
    }

    /**
     * Canonical stable stringify: object keys are sorted lexicographically
     * (UTF-16 code-unit order, matching JavaScript {@code <}), arrays keep their
     * element order, and the result is a compact JSON string.
     */
    public static String stableStringify(Object value) {
        return writeCanonical(value);
    }

    // ---------------------------------------------------------------------
    // Package-private primitives (visible to tests in this package)
    // ---------------------------------------------------------------------

    /** Mirrors {@code getCanonicalToolCaller}: program callers keep their id, all others are direct. */
    public static Object getCanonicalToolCaller(JsonNode toolCall) {
        if (toolCall != null && toolCall.isObject() && toolCall.has("caller")) {
            JsonNode caller = toolCall.get("caller");
            if (caller != null && caller.isObject()) {
                JsonNode callerType = caller.get("type");
                if (callerType != null && callerType.isTextual() && "program".equals(callerType.textValue())) {
                    Map<String, Object> program = new LinkedHashMap<>();
                    program.put("type", "program");
                    JsonNode callerId = caller.get("callerId");
                    if (callerId != null) {
                        if (callerId.isNull()) {
                            program.put("callerId", null);
                        } else if (callerId.isTextual()) {
                            program.put("callerId", callerId.textValue());
                        } else {
                            program.put("callerId", callerId);
                        }
                    }
                    return program;
                }
            }
        }
        return Map.of("type", "direct");
    }

    /** Mirrors {@code canonicalizeToolName}: hosted-MCP state keys and computer aliasing. */
    static String canonicalizeToolName(String toolName, JsonNode toolCall) {
        String type = typeOf(toolCall);
        if ("hosted_tool_call".equals(type)) {
            return getHostedMcpApprovalToolName(toolName, toolCall);
        }
        if ("computer_call".equals(type)
                && ("computer".equals(toolName) || "computer_use_preview".equals(toolName))) {
            return "computer";
        }
        return toolName;
    }

    /**
     * True when the call carries a hosted MCP approval request identity. Mirrors
     * {@code getHostedMcpApprovalRequestIdentity(toolCall) !== undefined} as used by
     * {@code runContext.ts} when it picks between hosted and tool-wide sticky records.
     */
    public static boolean hasHostedMcpApprovalRequestIdentity(JsonNode toolCall) {
        return getHostedMcpApprovalRequestIdentity(toolCall) != null;
    }

    /** Mirrors {@code getHostedMcpApprovalToolName}: bind the identity state key when available. */
    public static String getHostedMcpApprovalToolName(String toolName, JsonNode toolCall) {
        HostedMcpApprovalRequestIdentity identity = getHostedMcpApprovalRequestIdentity(toolCall);
        if (identity != null) {
            String stateKey = getHostedMcpApprovalStateKey(identity);
            if (stateKey != null) {
                return stateKey;
            }
        }
        return toolName;
    }

    /** Mirrors {@code getInvocationPayload}: per-type payload extraction. */
    static Object getInvocationPayload(JsonNode toolCall) {
        String type = typeOf(toolCall);
        if ("function_call".equals(type)) {
            JsonNode arguments = toolCall.get("arguments");
            if (arguments == null || arguments.isNull()) {
                Map<String, Object> raw = new LinkedHashMap<>();
                raw.put("format", "raw");
                raw.put("value", null);
                return raw;
            }
            if (arguments.isTextual()) {
                return normalizeJsonString(arguments.textValue());
            }
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("format", "raw");
            raw.put("value", arguments);
            return raw;
        }
        if ("hosted_tool_call".equals(type)) {
            JsonNode providerData = toolCall.get("providerData");
            JsonNode argsNode = null;
            JsonNode ownArgs = toolCall.get("arguments");
            if (ownArgs != null && !ownArgs.isNull()) {
                argsNode = ownArgs;
            } else if (providerData != null && providerData.isObject()) {
                argsNode = providerData.get("arguments");
            }
            String serverLabel = null;
            if (providerData != null && providerData.isObject()) {
                JsonNode serverLabelNode = providerData.get("server_label");
                if (serverLabelNode != null && serverLabelNode.isTextual()) {
                    serverLabel = serverLabelNode.textValue();
                } else {
                    JsonNode serverLabelCamel = providerData.get("serverLabel");
                    if (serverLabelCamel != null && serverLabelCamel.isTextual()) {
                        serverLabel = serverLabelCamel.textValue();
                    }
                }
            }
            Map<String, Object> hosted = new LinkedHashMap<>();
            if (serverLabel != null) {
                hosted.put("serverLabel", serverLabel);
            }
            if (argsNode != null && argsNode.isTextual()) {
                hosted.put("arguments", normalizeJsonString(argsNode.textValue()));
            } else if (argsNode != null) {
                hosted.put("arguments", argsNode);
            } else {
                hosted.put("arguments", null);
            }
            return hosted;
        }
        if ("computer_call".equals(type)) {
            JsonNode actions = toolCall.get("actions");
            if (actions != null && !actions.isNull()) {
                return actions;
            }
            JsonNode action = toolCall.get("action");
            if (action != null && !action.isNull()) {
                return action;
            }
            return OMIT;
        }
        if ("shell_call".equals(type)) {
            JsonNode action = toolCall.get("action");
            if (action != null && !action.isNull()) {
                return action;
            }
            return OMIT;
        }
        if ("apply_patch_call".equals(type)) {
            JsonNode operation = toolCall.get("operation");
            if (operation != null && !operation.isNull()) {
                return operation;
            }
            return OMIT;
        }
        return OMIT;
    }

    /** Mirrors {@code normalizeJsonString}: token-encoded JSON, falling back to raw text. */
    static Object normalizeJsonString(String value) {
        try {
            String encoded = encodeJsonNumbers(value);
            JsonNode parsed = JSON.readTree(encoded);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("format", "json");
            result.put("value", parsed);
            return result;
        } catch (ToolInvocationException ex) {
            return raw(value);
        } catch (JsonProcessingException ex) {
            return raw(value);
        }
    }

    /** Mirrors {@code encodeJsonNumbers}: replace JSON numbers and reserved-prefix strings with tokens. */
    static String encodeJsonNumbers(String value) {
        StringBuilder encoded = new StringBuilder();
        int index = 0;
        int length = value.length();
        while (index < length) {
            char character = value.charAt(index);
            if (character == '"') {
                int end = index + 1;
                while (end < length) {
                    char current = value.charAt(end);
                    if (current == '\\') {
                        end += 2;
                        continue;
                    }
                    if (current == '"') {
                        end += 1;
                        break;
                    }
                    end += 1;
                }
                String token = value.substring(index, end);
                String decoded = parseJsonStringLiteral(token);
                if (decoded.startsWith(JSON_TOKEN_PREFIX)) {
                    encoded.append(quote(JSON_TOKEN_PREFIX + "string:" + decoded));
                } else {
                    encoded.append(token);
                }
                index = end;
                continue;
            }
            if (character == '-' || (character >= '0' && character <= '9')) {
                String match = matchJsonNumber(value, index);
                if (match == null) {
                    throw new ToolInvocationException("Invalid JSON number in tool invocation");
                }
                encoded.append(quote(JSON_TOKEN_PREFIX + "number:" + canonicalizeJsonNumber(match)));
                index += match.length();
                continue;
            }
            encoded.append(character);
            index += 1;
        }
        return encoded.toString();
    }

    /** Mirrors {@code canonicalizeJsonNumber}: strip leading/trailing zeros into a canonical mantissa+exponent. */
    static String canonicalizeJsonNumber(String value) {
        String lower = value.toLowerCase();
        String[] expParts = lower.split("e", 2);
        String mantissa = expParts[0];
        String exponentText = expParts.length == 2 ? expParts[1] : "0";
        boolean negative = mantissa.startsWith("-");
        String unsignedMantissa = negative ? mantissa.substring(1) : mantissa;
        int dot = unsignedMantissa.indexOf('.');
        String integer = dot < 0 ? unsignedMantissa : unsignedMantissa.substring(0, dot);
        String fraction = dot < 0 ? "" : unsignedMantissa.substring(dot + 1);
        String digits = (integer + fraction).replaceFirst("^0+", "");
        if (digits.isEmpty()) {
            return negative ? "-0" : "0";
        }
        BigInteger exponent = new BigInteger(exponentText)
                .subtract(BigInteger.valueOf(fraction.length()));
        while (digits.endsWith("0")) {
            digits = digits.substring(0, digits.length() - 1);
            exponent = exponent.add(BigInteger.ONE);
        }
        return (negative ? "-" : "") + digits + "e" + exponent;
    }

    // ---------------------------------------------------------------------
    // Hosted-MCP approval identity
    // ---------------------------------------------------------------------

    private record HostedMcpApprovalRequestIdentity(String requestId, String serverLabel, String toolName) {
    }

    /** Mirrors {@code getHostedMcpApprovalRequestIdentity}. */
    private static HostedMcpApprovalRequestIdentity getHostedMcpApprovalRequestIdentity(JsonNode value) {
        if (value == null || !value.isObject()) {
            return null;
        }
        JsonNode rawItem = value.get("rawItem");
        JsonNode candidate = rawItem != null && rawItem.isObject() ? rawItem : value;
        if (!isHostedToolCall(candidate)) {
            return null;
        }
        JsonNode providerData = candidate.get("providerData");
        if (providerData == null || !providerData.isObject()) {
            return null;
        }
        JsonNode providerDataType = providerData.get("type");
        if (providerDataType != null) {
            if (providerDataType.isNull()) {
                return null;
            }
            if (!providerDataType.isTextual() || !"mcp_approval_request".equals(providerDataType.textValue())) {
                return null;
            }
        }
        String serverLabel = textOrNull(providerData.get("server_label"));
        String serverLabelCamel = textOrNull(providerData.get("serverLabel"));
        String itemId = textOrNull(providerData.get("itemId"));
        if (providerDataType == null
                && !isNonEmpty(serverLabel)
                && !(isNonEmpty(serverLabelCamel) && isNonEmpty(itemId))) {
            return null;
        }

        String requestId = firstNonEmpty(
                textOrNull(providerData.get("id")),
                itemId,
                textOrNull(candidate.get("id")));
        String serverLabelValue = isNonEmpty(serverLabel) ? serverLabel : serverLabelCamel;
        String toolName = null;
        String providerToolName = textOrNull(providerData.get("name"));
        if (isNonEmpty(providerToolName)) {
            toolName = providerToolName;
        } else {
            String rawToolName = textOrNull(candidate.get("name"));
            if (isNonEmpty(rawToolName) && !"mcp_approval_request".equals(rawToolName)) {
                toolName = rawToolName;
            }
        }
        if (serverLabelValue == null && toolName == null) {
            return null;
        }
        return new HostedMcpApprovalRequestIdentity(requestId, serverLabelValue, toolName);
    }

    /** Mirrors {@code getHostedMcpApprovalStateKey}. */
    private static String getHostedMcpApprovalStateKey(HostedMcpApprovalRequestIdentity identity) {
        if (isNonEmpty(identity.serverLabel()) && isNonEmpty(identity.toolName())) {
            try {
                return JSON.writeValueAsString(List.of("hosted_mcp", identity.serverLabel(), identity.toolName()));
            } catch (JsonProcessingException ex) {
                throw new ToolInvocationException("Unable to encode hosted MCP approval state key", ex);
            }
        }
        return null;
    }

    private static boolean isHostedToolCall(JsonNode node) {
        JsonNode type = node.get("type");
        return type != null && type.isTextual() && "hosted_tool_call".equals(type.textValue());
    }

    // ---------------------------------------------------------------------
    // Canonical writer
    // ---------------------------------------------------------------------

    private static String writeCanonical(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof JsonNode node) {
            return writeNode(node);
        }
        if (value instanceof String text) {
            return quote(text);
        }
        if (value instanceof Character c) {
            return quote(c.toString());
        }
        if (value instanceof Boolean bool) {
            return bool ? "true" : "false";
        }
        if (value instanceof Number number) {
            return writeNumber(number);
        }
        if (value instanceof Map<?, ?> map) {
            return writeMap(map);
        }
        if (value instanceof List<?> list) {
            return writeList(list);
        }
        if (value.getClass().isArray()) {
            return writeArray(value);
        }
        throw unsupported("Unsupported value in tool invocation");
    }

    private static String writeNode(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return "null";
        }
        if (node.isTextual()) {
            return quote(node.textValue());
        }
        if (node.isBoolean()) {
            return node.booleanValue() ? "true" : "false";
        }
        if (node.isNumber()) {
            return writeNodeNumber(node);
        }
        if (node.isArray()) {
            StringBuilder sb = new StringBuilder("[");
            Iterator<JsonNode> elements = node.elements();
            boolean first = true;
            while (elements.hasNext()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(writeNode(elements.next()));
            }
            return sb.append(']').toString();
        }
        if (node.isObject()) {
            List<String> keys = new ArrayList<>();
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) {
                keys.add(names.next());
            }
            keys.sort(Comparator.naturalOrder());
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (String key : keys) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(quote(key)).append(':').append(writeNode(node.get(key)));
            }
            return sb.append('}').toString();
        }
        throw unsupported("Unsupported JsonNode in tool invocation");
    }

    private static String writeNodeNumber(JsonNode node) {
        if (node.isIntegralNumber()) {
            return node.asText();
        }
        if (node.isFloatingPointNumber()) {
            if (node.isDouble() || node.isFloat()) {
                double d = node.doubleValue();
                rejectNonFinite(d);
                if (d == 0.0) {
                    return "0";
                }
                return formatDouble(d);
            }
            return normalizeExponent(node.asText());
        }
        return node.asText();
    }

    private static String writeNumber(Number value) {
        if (value instanceof BigDecimal bigDecimal) {
            return normalizeExponent(bigDecimal.toString());
        }
        if (value instanceof BigInteger bigInteger) {
            return bigInteger.toString();
        }
        if (value instanceof Double d) {
            rejectNonFinite(d);
            if (d == 0.0) {
                return "0";
            }
            return formatDouble(d);
        }
        if (value instanceof Float f) {
            rejectNonFinite(f);
            if (f == 0.0f) {
                return "0";
            }
            return formatDouble(f.doubleValue());
        }
        return value.toString();
    }

    private static String writeMap(Map<?, ?> map) {
        List<String> keys = new ArrayList<>(map.size());
        for (Object key : map.keySet()) {
            keys.add(String.valueOf(key));
        }
        keys.sort(Comparator.naturalOrder());
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (String key : keys) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(quote(key)).append(':').append(writeCanonical(map.get(key)));
        }
        return sb.append('}').toString();
    }

    private static String writeList(List<?> list) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (Object item : list) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(writeCanonical(item));
        }
        return sb.append(']').toString();
    }

    private static String writeArray(Object array) {
        int length = Array.getLength(array);
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(writeCanonical(Array.get(array, i)));
        }
        return sb.append(']').toString();
    }

    /**
     * Formats a floating-point value in a JavaScript-compatible way where practical:
     * integral values print without a decimal point or exponent (matching
     * {@code JSON.stringify} of a JS number), and larger values use JS-style
     * {@code mantissa e+exp} notation.
     */
    private static String formatDouble(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e21) {
            if (Math.abs(d) <= (double) Long.MAX_VALUE) {
                return Long.toString((long) d);
            }
            return BigDecimal.valueOf(d).toPlainString();
        }
        return normalizeExponent(Double.toString(d));
    }

    /** Normalizes an exponent-bearing decimal into JS-style {@code mantissa e+exp} form. */
    private static String normalizeExponent(String text) {
        int e = text.indexOf('E');
        if (e < 0) {
            if (text.endsWith(".0")) {
                return text.substring(0, text.length() - 2);
            }
            return text;
        }
        String mantissa = text.substring(0, e);
        String exponent = text.substring(e + 1);
        if (mantissa.endsWith(".0")) {
            mantissa = mantissa.substring(0, mantissa.length() - 2);
        }
        if (!exponent.startsWith("-")) {
            exponent = "+" + exponent;
        }
        return mantissa + "e" + exponent;
    }

    private static void rejectNonFinite(double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            throw unsupported("Non-finite number in tool invocation");
        }
    }

    private static ToolInvocationException unsupported(String message) {
        return new ToolInvocationException(message);
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static String typeOf(JsonNode toolCall) {
        if (toolCall == null || !toolCall.isObject()) {
            return null;
        }
        JsonNode typeNode = toolCall.get("type");
        return typeNode != null && typeNode.isTextual() ? typeNode.textValue() : null;
    }

    private static JsonNode toJsonNode(Object value) {
        if (value == null) {
            return JSON.getNodeFactory().nullNode();
        }
        if (value instanceof JsonNode node) {
            return node;
        }
        return JSON.valueToTree(value);
    }

    private static String quote(String text) {
        if (text == null) {
            return "null";
        }
        return "\"" + new String(STRING_ENCODER.quoteAsString(text)) + "\"";
    }

    private static String parseJsonStringLiteral(String token) {
        try {
            JsonNode node = JSON.readTree(token);
            if (node != null && node.isTextual()) {
                return node.textValue();
            }
        } catch (JsonProcessingException ex) {
            // fall through
        }
        throw new ToolInvocationException("Invalid JSON string in tool invocation");
    }

    /** Matches the reference {@code /^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?/}. */
    private static String matchJsonNumber(String value, int start) {
        int index = start;
        int length = value.length();
        if (index < length && value.charAt(index) == '-') {
            index++;
        }
        if (index >= length) {
            return null;
        }
        char first = value.charAt(index);
        if (first == '0') {
            index++;
        } else if (first >= '1' && first <= '9') {
            index++;
            while (index < length && isAsciiDigit(value.charAt(index))) {
                index++;
            }
        } else {
            return null;
        }
        if (index < length && value.charAt(index) == '.') {
            index++;
            int fractionStart = index;
            while (index < length && isAsciiDigit(value.charAt(index))) {
                index++;
            }
            if (index == fractionStart) {
                return null;
            }
        }
        if (index < length && (value.charAt(index) == 'e' || value.charAt(index) == 'E')) {
            index++;
            if (index < length && (value.charAt(index) == '+' || value.charAt(index) == '-')) {
                index++;
            }
            int exponentStart = index;
            while (index < length && isAsciiDigit(value.charAt(index))) {
                index++;
            }
            if (index == exponentStart) {
                return null;
            }
        }
        return value.substring(start, index);
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isNonEmpty(String value) {
        return value != null && !value.isEmpty();
    }

    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.textValue() : null;
    }

    private static String firstNonEmpty(String... candidates) {
        for (String candidate : candidates) {
            if (isNonEmpty(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static Map<String, Object> raw(String value) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("format", "raw");
        result.put("value", value);
        return result;
    }
}
