package io.agenticbox.tool.invocation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tool-invocation fingerprinting, mirroring the cases in the reference
 * {@code toolInvocationReplay.test.ts} plus focused unit checks for the
 * canonical number encoding and caller/tool-name canonicalization.
 */
class ToolInvocationFingerprintTest {

    private final ObjectMapper json = new ObjectMapper();

    /** The literal six-character text backslash-u-0-0-0-0 (not the NUL character). */
    private static final String BACKSLASH_U0000 = "\\" + "u0000";

    // ---------------------------------------------------------------------
    // Source-derived cases
    // ---------------------------------------------------------------------

    @Test
    void canonicalizesUnicodeObjectKeysWithoutLocaleDependentOrdering() throws Exception {
        JsonNode call = functionCall("unicode-order", "unicode_tool", "{\"ä\":1,\"z\":2}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint(call.path("name").asText(), call);
        assertTrue(fingerprint.indexOf("\"z\"") < fingerprint.indexOf("\"ä\""));
        assertTrue(fingerprint.contains("\"toolName\":\"unicode_tool\""));
    }

    @Test
    void canonicalizesJsonNumbersWithoutUnsafeIntegerCollisions() throws Exception {
        JsonNode first = functionCall("unsafe-number", "numeric_tool", "{\"n\":9007199254740992}");
        JsonNode second = functionCall("unsafe-number", "numeric_tool", "{\"n\":9007199254740993}");

        assertNotEquals(
                ToolInvocationFingerprint.getToolInvocationFingerprint(first.path("name").asText(), first),
                ToolInvocationFingerprint.getToolInvocationFingerprint(second.path("name").asText(), second));

        JsonNode firstHosted = hostedCall("unsafe-hosted-number", "server", "{\"n\":9007199254740992}");
        JsonNode secondHosted = hostedCall("unsafe-hosted-number", "server", "{\"n\":9007199254740993}");
        assertNotEquals(
                ToolInvocationFingerprint.getToolInvocationFingerprint("numeric_hosted_tool", firstHosted),
                ToolInvocationFingerprint.getToolInvocationFingerprint("numeric_hosted_tool", secondHosted));
    }

    @Test
    void distinguishesSignedZero() throws Exception {
        JsonNode positiveZero = functionCall("signed-zero", "numeric_tool", "{\"n\":0}");
        JsonNode negativeZero = functionCall("signed-zero", "numeric_tool", "{\"n\":-0}");

        assertNotEquals(
                ToolInvocationFingerprint.getToolInvocationFingerprint(positiveZero.path("name").asText(), positiveZero),
                ToolInvocationFingerprint.getToolInvocationFingerprint(negativeZero.path("name").asText(), negativeZero));
    }

    @Test
    void canonicalizesDirectCallersAndDistinguishesProgramOwnership() throws Exception {
        JsonNode call = functionCall("caller-identity", "owned_tool", "{\"value\":\"safe\"}");

        JsonNode directCaller = call.deepCopy();
        ((ObjectNode) directCaller).set("caller", json.valueToTree(Map.of("type", "direct")));

        assertEquals(
                ToolInvocationFingerprint.getToolInvocationFingerprint("owned_tool", call),
                ToolInvocationFingerprint.getToolInvocationFingerprint("owned_tool", directCaller));

        JsonNode programA = call.deepCopy();
        ((ObjectNode) programA)
                .set("caller", json.valueToTree(Map.of("type", "program", "callerId", "program-call-a")));
        JsonNode programB = call.deepCopy();
        ((ObjectNode) programB)
                .set("caller", json.valueToTree(Map.of("type", "program", "callerId", "program-call-b")));

        assertNotEquals(
                ToolInvocationFingerprint.getToolInvocationFingerprint("owned_tool", programA),
                ToolInvocationFingerprint.getToolInvocationFingerprint("owned_tool", programB));
    }

    @Test
    void distinguishesToolNames() throws Exception {
        JsonNode call = functionCall("name-distinction", "first_tool", "{}");
        JsonNode renamed = functionCall("name-distinction", "second_tool", "{}");
        assertNotEquals(
                ToolInvocationFingerprint.getToolInvocationFingerprint("first_tool", call),
                ToolInvocationFingerprint.getToolInvocationFingerprint("second_tool", renamed));
    }

    // ---------------------------------------------------------------------
    // Per-type payloads and canonical tool names
    // ---------------------------------------------------------------------

    @Test
    void functionCallPayloadIsNormalizedJson() throws Exception {
        JsonNode call = functionCall("payload-json", "json_tool", "{\"b\":2,\"a\":1}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("json_tool", call);
        assertTrue(fingerprint.contains("\"format\":\"json\""));
        // Tokenized number proves JSON-mode encoding ran.
        assertTrue(fingerprint.contains(BACKSLASH_U0000 + "openai-agents-json:number:1e0"));
    }

    @Test
    void invalidArgumentsFallBackToRawFormat() throws Exception {
        JsonNode call = functionCall("payload-raw", "raw_tool", "not json");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("raw_tool", call);
        assertTrue(fingerprint.contains("\"format\":\"raw\""));
        assertTrue(fingerprint.contains("\"value\":\"not json\""));
    }

    @Test
    void shellCallPayloadIsAction() throws Exception {
        JsonNode call = json.readTree("{\"type\":\"shell_call\",\"callId\":\"shell\",\"status\":\"completed\","
                + "\"action\":{\"commands\":[\"echo safe\"]}}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("shell", call);
        assertTrue(fingerprint.contains("\"payload\":{\"commands\":[\"echo safe\"]}"),
                "shell payload should be the action object; got " + fingerprint);
    }

    @Test
    void applyPatchCallPayloadIsOperation() throws Exception {
        JsonNode call = json.readTree("{\"type\":\"apply_patch_call\",\"callId\":\"patch\",\"status\":\"completed\","
                + "\"operation\":{\"type\":\"update_file\",\"path\":\"README.md\",\"diff\":\"diff --git\"}}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("apply_patch", call);
        assertTrue(fingerprint.contains("\"payload\":{\"diff\":\"diff --git\",\"path\":\"README.md\",\"type\":\"update_file\"}"),
                "apply_patch payload should be the operation object; got " + fingerprint);
    }

    @Test
    void computerCallPayloadIsAction() throws Exception {
        JsonNode call = json.readTree("{\"type\":\"computer_call\",\"callId\":\"computer\",\"status\":\"completed\","
                + "\"action\":{\"type\":\"screenshot\"}}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("computer", call);
        assertTrue(fingerprint.contains("\"payload\":{\"type\":\"screenshot\"}"),
                "computer payload should be the action object; got " + fingerprint);
    }

    @Test
    void computerToolNameIsCanonicalized() throws Exception {
        JsonNode call = json.readTree("{\"type\":\"computer_call\",\"callId\":\"computer\",\"status\":\"completed\","
                + "\"action\":{\"type\":\"screenshot\"}}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("computer_use_preview", call);
        assertTrue(fingerprint.contains("\"toolName\":\"computer\""),
                "computer_use_preview must canonicalize to computer; got " + fingerprint);
    }

    @Test
    void hostedMcpApprovalRequestBindsStateKeyAsToolName() throws Exception {
        JsonNode call = json.readTree("{\"type\":\"hosted_tool_call\",\"id\":\"hosted-approve\",\"name\":\"lookup\","
                + "\"arguments\":\"{\\\"account\\\":\\\"123\\\"}\",\"status\":\"in_progress\","
                + "\"providerData\":{\"type\":\"mcp_approval_request\",\"id\":\"req-1\",\"name\":\"lookup\","
                + "\"server_label\":\"accounts\"}}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("lookup", call);
        assertTrue(fingerprint.contains("\"toolName\":\"[\\\"hosted_mcp\\\",\\\"accounts\\\",\\\"lookup\\\"]\""),
                "hosted approval tool name should be the state key; got " + fingerprint);
    }

    @Test
    void hostedMcpApprovalDifferentServerIsDistinct() throws Exception {
        JsonNode serverA = json.readTree("{\"type\":\"hosted_tool_call\",\"id\":\"a\",\"name\":\"lookup\","
                + "\"status\":\"in_progress\",\"providerData\":{\"server_label\":\"server_a\"}}");
        JsonNode serverB = json.readTree("{\"type\":\"hosted_tool_call\",\"id\":\"b\",\"name\":\"lookup\","
                + "\"status\":\"in_progress\",\"providerData\":{\"server_label\":\"server_b\"}}");
        assertNotEquals(
                ToolInvocationFingerprint.getToolInvocationFingerprint("lookup", serverA),
                ToolInvocationFingerprint.getToolInvocationFingerprint("lookup", serverB));
    }

    @Test
    void hostedCallWithoutApprovalIdentityKeepsToolName() throws Exception {
        JsonNode call = json.readTree("{\"type\":\"hosted_tool_call\",\"name\":\"web_search\","
                + "\"arguments\":\"{\\\"query\\\":\\\"x\\\"}\",\"status\":\"completed\"}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("web_search", call);
        assertTrue(fingerprint.contains("\"toolName\":\"web_search\""));
        assertTrue(fingerprint.contains("\"arguments\":{\"format\":\"json\""));
    }

    // ---------------------------------------------------------------------
    // Null / empty / edge behavior
    // ---------------------------------------------------------------------

    @Test
    void emptyArgumentsProduceStableFingerprint() throws Exception {
        JsonNode call = functionCall("empty-args", "empty_tool", "{}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("empty_tool", call);
        assertTrue(fingerprint.contains("\"format\":\"json\""), "empty args parse as json; got " + fingerprint);
        assertTrue(fingerprint.contains("\"value\":{}"), "empty args produce an empty value; got " + fingerprint);
        assertEquals(ToolInvocationFingerprint.getToolInvocationFingerprint("empty_tool", call), fingerprint);
    }

    @Test
    void nullArgumentsAreRaw() throws Exception {
        JsonNode call = json.readTree("{\"type\":\"function_call\",\"callId\":\"null-args\",\"name\":\"null_tool\","
                + "\"arguments\":null}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("null_tool", call);
        assertTrue(fingerprint.contains("\"format\":\"raw\""), "null arguments should be raw; got " + fingerprint);
    }

    @Test
    void fingerprintToolNameRoundTrips() throws Exception {
        JsonNode call = functionCall("roundtrip", "roundtrip_tool", "{\"a\":1}");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("roundtrip_tool", call);
        assertEquals("roundtrip_tool", ToolInvocationFingerprint.getToolInvocationNameFromFingerprint(fingerprint));
    }

    @Test
    void malformedFingerprintYieldsNullToolName() {
        assertNull(ToolInvocationFingerprint.getToolInvocationNameFromFingerprint(null));
        assertNull(ToolInvocationFingerprint.getToolInvocationNameFromFingerprint("not json"));
        assertNull(ToolInvocationFingerprint.getToolInvocationNameFromFingerprint("[1,2]"));
        assertNull(ToolInvocationFingerprint.getToolInvocationNameFromFingerprint("{\"toolName\":42}"));
    }

    @Test
    void handoffToolInvocationName() {
        assertEquals("handoff:payments", ToolInvocationFingerprint.getHandoffToolInvocationName("payments"));
    }

    // ---------------------------------------------------------------------
    // Package-private primitives
    // ---------------------------------------------------------------------

    @Test
    void canonicalizeJsonNumberExamples() {
        assertEquals("9007199254740992e0", ToolInvocationFingerprint.canonicalizeJsonNumber("9007199254740992"));
        assertEquals("9007199254740993e0", ToolInvocationFingerprint.canonicalizeJsonNumber("9007199254740993"));
        assertEquals("-0", ToolInvocationFingerprint.canonicalizeJsonNumber("-0"));
        assertEquals("0", ToolInvocationFingerprint.canonicalizeJsonNumber("0"));
        assertEquals("15e-1", ToolInvocationFingerprint.canonicalizeJsonNumber("1.50"));
        assertEquals("15e-1", ToolInvocationFingerprint.canonicalizeJsonNumber("1.5"));
        assertEquals("1e-3", ToolInvocationFingerprint.canonicalizeJsonNumber("0.001"));
        assertEquals("1e2", ToolInvocationFingerprint.canonicalizeJsonNumber("100"));
        assertEquals("1e3", ToolInvocationFingerprint.canonicalizeJsonNumber("1e3"));
        assertEquals("-5e-1", ToolInvocationFingerprint.canonicalizeJsonNumber("-0.5"));
    }

    @Test
    void encodeJsonNumbersTokensNumbersAndSkipsStrings() {
        assertEquals("{\"n\":\"" + BACKSLASH_U0000 + "openai-agents-json:number:1e0\"}",
                ToolInvocationFingerprint.encodeJsonNumbers("{\"n\":1}"));
        // Strings are left untouched, even when they look numeric.
        assertEquals("{\"s\":\"123\"}",
                ToolInvocationFingerprint.encodeJsonNumbers("{\"s\":\"123\"}"));
    }

    @Test
    void encodeJsonNumbersEscapesReservedPrefixStrings() {
        String reserved = "{\"s\":\"" + BACKSLASH_U0000 + "openai-agents-json:custom\"}";
        String encoded = ToolInvocationFingerprint.encodeJsonNumbers(reserved);
        assertTrue(encoded.contains(BACKSLASH_U0000 + "openai-agents-json:string:"
                        + BACKSLASH_U0000 + "openai-agents-json:custom"),
                "reserved-prefix strings must be re-encoded; got " + encoded);
    }

    @Test
    void unsupportedToolCallTypeOmitsPayload() {
        JsonNode call = json.getNodeFactory().objectNode().put("type", "tool_search_call");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("search", call);
        assertTrue(fingerprint.contains("\"toolName\":\"search\""));
        assertFalse(fingerprint.contains("\"payload\""), "unknown payload must be omitted; got " + fingerprint);
    }

    @Test
    void nonObjectToolCallStillFingerprints() throws Exception {
        JsonNode call = json.readTree("\"hello\"");
        String fingerprint = ToolInvocationFingerprint.getToolInvocationFingerprint("weird", call);
        assertTrue(fingerprint.contains("\"toolName\":\"weird\""));
        assertTrue(fingerprint.contains("\"caller\":{\"type\":\"direct\"}"));
    }

    @Test
    void nonFiniteNumberInPayloadIsRejected() {
        ObjectNode call = json.createObjectNode();
        call.put("type", "shell_call");
        call.put("callId", "nan");
        call.put("status", "completed");
        ObjectNode action = call.putObject("action");
        action.putArray("commands");
        action.set("scale", json.getNodeFactory().numberNode(Double.NaN));
        assertThrows(ToolInvocationException.class,
                () -> ToolInvocationFingerprint.getToolInvocationFingerprint("shell", call));
    }

    @Test
    void callIdPrefersHostedRequestThenCallIdThenProviderIds() throws Exception {
        assertEquals("call-1", ToolInvocationFingerprint.getToolInvocationCallId(
                functionCall("call-1", "work", "{}")));

        ObjectNode item = json.createObjectNode();
        item.put("id", "item-1");
        item.putObject("providerData").put("itemId", "provider-item-1");
        assertEquals("item-1", ToolInvocationFingerprint.getToolInvocationCallId(item));

        ObjectNode providerOnly = json.createObjectNode();
        providerOnly.putObject("providerData").put("itemId", "provider-item-2");
        assertEquals("provider-item-2", ToolInvocationFingerprint.getToolInvocationCallId(providerOnly));

        assertEquals("hosted-1", ToolInvocationFingerprint.getToolInvocationCallId(
                hostedCall("hosted-1", "server", "{}")));
        assertNull(ToolInvocationFingerprint.getToolInvocationCallId(json.createObjectNode()));
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private static JsonNode functionCall(String callId, String name, String argumentsJson) throws Exception {
        return new ObjectMapper().readTree("{\"type\":\"function_call\",\"callId\":\"" + callId
                + "\",\"name\":\"" + name + "\",\"status\":\"completed\",\"arguments\":"
                + jsonString(argumentsJson) + "}");
    }

    private static JsonNode hostedCall(String id, String serverLabel, String argumentsJson) throws Exception {
        return new ObjectMapper().readTree("{\"type\":\"hosted_tool_call\",\"name\":\"numeric_hosted_tool\","
                + "\"status\":\"completed\",\"providerData\":{\"id\":\"" + id + "\",\"server_label\":\""
                + serverLabel + "\",\"arguments\":" + jsonString(argumentsJson) + "}}");
    }

    private static String jsonString(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
