package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/**
 * The blocked-output stand-in and the message a guardrail rejection is reported with: the record
 * keeps the call's identity, drops its payload, and every broken formatter fails closed.
 */
class BlockedOutputMessageTest {
    private static ObjectNode result(String callId, String output) {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call_result").put("name", "measure").put("callId", callId);
        node.set("output", JsonNodeFactory.instance.objectNode().put("type", "text")
                .put("text", output));
        return node;
    }

    private static OutputGuardrailMessages.Args args() {
        return new OutputGuardrailMessages.Args(OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT,
                "no_secrets", null, null);
    }

    @Test
    void theStandInKeepsIdentityAndDropsThePayload() {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "function_call_result").put("name", "measure").put("namespace", "db")
                .put("callId", "c1").put("id", "item_1").put("status", "completed");
        node.put("output", "secret");

        var sanitized = BlockedToolOutput.sanitize(node);

        assertEquals("function_call_result", sanitized.path("type").asText());
        assertEquals("measure", sanitized.path("name").asText());
        assertEquals("db", sanitized.path("namespace").asText());
        assertEquals("c1", sanitized.path("callId").asText());
        assertEquals("item_1", sanitized.path("id").asText());
        assertEquals("completed", sanitized.path("status").asText());
        assertEquals(OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT,
                sanitized.path("output").asText());
        assertFalse(sanitized.path("output").isObject(), "the provider payload never survives");
    }

    @Test
    void optionalFieldsStayAbsentWhenTheProviderOmittedThem() {
        var sanitized = BlockedToolOutput.sanitize(result("c1", "secret"));

        assertFalse(sanitized.has("namespace"));
        assertFalse(sanitized.has("id"));
        assertFalse(sanitized.has("status"));
    }

    @Test
    void aCustomMessageReplacesTheDefault() {
        var sanitized = BlockedToolOutput.sanitize(result("c1", "secret"), "withheld here");

        assertEquals("withheld here", sanitized.path("output").asText());
    }

    @Test
    void onlyAnExactStandInCountsAsCanonical() {
        var sanitized = BlockedToolOutput.sanitize(result("c1", "secret"));

        assertTrue(BlockedToolOutput.isCanonicalPayload(sanitized));
        assertFalse(BlockedToolOutput.isCanonicalPayload(result("c1", "secret")),
                "the original payload is not the stand-in");
        assertFalse(BlockedToolOutput.isCanonicalPayload(JsonNodeFactory.instance.objectNode()),
                "anything else is refused");
    }

    @Test
    void anItemThatIsNotAResultIsRefused() {
        var message = JsonNodeFactory.instance.objectNode().put("type", "message");

        assertThrows(IllegalArgumentException.class, () -> BlockedToolOutput.sanitize(message));
        assertFalse(BlockedToolOutput.isCanonicalPayload(message));
    }

    @Test
    void aFixedMessageIsUsedVerbatimAndAnEmptyOneFallsBack() {
        assertEquals("custom", OutputGuardrailMessages.resolve("custom", args()));
        assertEquals(OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT,
                OutputGuardrailMessages.resolve("", args()));
    }

    @Test
    void aFormatterReceivesTheGuardrailName() {
        var seen = new String[1];
        var resolved = OutputGuardrailMessages.resolve(
                formatterArgs -> {
                    seen[0] = formatterArgs.guardrailName();
                    return "blocked by " + formatterArgs.guardrailName();
                }, args());

        assertEquals("blocked by no_secrets", resolved);
        assertEquals("no_secrets", seen[0]);
    }

    @Test
    void aThrowingOrEmptyFormatterFallsBackToThePlaceholder() {
        String throwing = OutputGuardrailMessages.resolve(
                formatterArgs -> {
                    throw new IllegalStateException("boom");
                }, args());
        String empty = OutputGuardrailMessages.resolve(formatterArgs -> "", args());
        String nothing = OutputGuardrailMessages.resolve((OutputGuardrailMessages.Formatter) null,
                args());

        assertEquals(OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT, throwing);
        assertEquals(OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT, empty);
        assertEquals(OutputGuardrailMessages.BLOCKED_TOOL_OUTPUT, nothing);
    }

    @Test
    void anUnconfiguredGuardrailHasNoResolver() {
        assertNull(OutputGuardrailMessages.resolver((String) null, () -> args()));
        assertNotNull(OutputGuardrailMessages.resolver("fixed", () -> args()));
        assertEquals("blocked: no_secrets", Objects.requireNonNull(
                OutputGuardrailMessages.resolver(formatterArgs -> "blocked: "
                        + formatterArgs.guardrailName(), () -> args())).apply("no_secrets"));
    }
}
