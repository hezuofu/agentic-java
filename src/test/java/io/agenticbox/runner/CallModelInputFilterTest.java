package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import org.junit.jupiter.api.Test;

/** Ports the {@code CallModelInputFilter} type pair from {@code runner/conversation.ts}. */
class CallModelInputFilterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void filterRewritesTheModelPayload() throws Exception {
        Agent agent = Agent.builder("a").build();
        ObjectNode data = MAPPER.createObjectNode().put("instructions", "raw");
        CallModelInputFilter filter = CallModelInputFilter.of(args -> {
            assertEquals(agent, args.agent());
            assertEquals(data, args.modelData());
            assertEquals(null, args.context());
            return MAPPER.createObjectNode().put("instructions", "redacted");
        });
        assertFalse(filter.preserveInputIdentity());
        assertEquals("redacted", filter.apply(new CallModelInputFilterArgs(data, agent, null))
                .get("instructions").asText());
    }

    @Test
    void identityPreservationIsOptIn() {
        assertTrue(CallModelInputFilter.preservingInputIdentity(args -> args.modelData())
                .preserveInputIdentity());
        assertTrue(CallModelInputFilter.of(args -> args.modelData(), true).preserveInputIdentity());
    }

    @Test
    void aNullResultIsRejected() {
        Agent agent = Agent.builder("a").build();
        CallModelInputFilter filter = CallModelInputFilter.of(args -> null);
        assertThrows(IllegalArgumentException.class, () ->
                filter.apply(new CallModelInputFilterArgs(MAPPER.createObjectNode(), agent, null)));
    }

    @Test
    void argumentsRequireModelDataAndAgent() {
        Agent agent = Agent.builder("a").build();
        assertThrows(IllegalArgumentException.class, () ->
                new CallModelInputFilterArgs(null, agent, null));
        assertThrows(IllegalArgumentException.class, () ->
                new CallModelInputFilterArgs(MAPPER.createObjectNode(), null, null));
    }
}
