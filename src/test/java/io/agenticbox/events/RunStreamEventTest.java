package io.agenticbox.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.model.StreamEvent;
import org.junit.jupiter.api.Test;

/** Ports {@code src/events.ts}. */
class RunStreamEventTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void rawModelEventDerivesItsSourceFromProviderData() {
        ObjectNode providerData = MAPPER.createObjectNode().put("rawModelEventSource", "chat_completions");
        StreamEvent model = new StreamEvent.GenericItem(null, null, providerData);
        assertEquals("model", model.type());

        RunRawModelStreamEvent event = RunRawModelStreamEvent.of(model);
        assertEquals("raw_model_stream_event", event.type());
        assertEquals("chat_completions", event.source());
        assertSame(model, event.data());
    }

    @Test
    void rawModelEventWithoutProviderSourceIsUnsourced() {
        StreamEvent model = new StreamEvent.GenericItem(null, null, null);
        assertNull(RunRawModelStreamEvent.of(model).source());
        assertNull(RunRawModelStreamEvent.getRawModelEventSource(null));
    }

    @Test
    void nonModelStreamEventsCarryNoSource() {
        StreamEvent started = new StreamEvent.ResponseStarted(MAPPER.createObjectNode()
                .put("rawModelEventSource", "ignored"));
        assertEquals("response_started", started.type());
        assertNull(RunRawModelStreamEvent.of(started).source());
    }

    @Test
    void explicitSourceOverridesDerivation() {
        ObjectNode providerData = MAPPER.createObjectNode().put("rawModelEventSource", "derived");
        RunRawModelStreamEvent event = new RunRawModelStreamEvent(
                new StreamEvent.GenericItem(null, null, providerData), "explicit");
        assertEquals("explicit", event.source());
    }

    @Test
    void itemEventCarriesNameAndItem() {
        RunItemStreamEvent event = new RunItemStreamEvent(RunItemStreamEventName.TOOL_CALLED, null);
        assertEquals("run_item_stream_event", event.type());
        assertEquals("tool_called", event.name().wireValue());
    }

    @Test
    void everyItemEventNameRoundTrips() {
        for (RunItemStreamEventName name : RunItemStreamEventName.values()) {
            assertEquals(name, RunItemStreamEventName.fromWire(name.wireValue()));
            assertEquals(name.wireValue(), name.toString());
        }
        assertTrue(java.util.Arrays.asList(RunItemStreamEventName.values()).size() == 10);
    }

    @Test
    void agentUpdatedEventCarriesTheNewAgent() {
        Agent agent = Agent.builder("triage").build();
        RunAgentUpdatedStreamEvent event = new RunAgentUpdatedStreamEvent(agent);
        assertEquals("agent_updated_stream_event", event.type());
        assertSame(agent, event.agent());
    }

    @Test
    void theThreeEventsFormTheSealedUnion() {
        RunStreamEvent[] events = {
            RunRawModelStreamEvent.of(new StreamEvent.GenericItem(null, null, null)),
            new RunItemStreamEvent(RunItemStreamEventName.MESSAGE_OUTPUT_CREATED, null),
            new RunAgentUpdatedStreamEvent(Agent.builder("a").build()),
        };
        assertEquals(
                java.util.List.of("raw_model_stream_event", "run_item_stream_event", "agent_updated_stream_event"),
                java.util.Arrays.stream(events).map(RunStreamEvent::type).toList());
    }
}
