package io.agenticbox.handoff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Ports the naming/message helpers from {@code src/handoff.ts}. */
class HandoffsTest {

    @Test
    void transferMessageIsTheAssistantEnvelope() {
        assertEquals("{\"assistant\":\"triage\"}", Handoffs.getTransferMessage("triage"));
        assertEquals("{\"assistant\":\"triage\"}",
                Handoffs.getTransferMessage(Agent.builder("triage").build()));
    }

    @Test
    void toolNameUsesTheFunctionToolFormOfTheAgentName() {
        // Case is preserved: only whitespace and non-alphanumerics become underscores.
        assertEquals("transfer_to_Support_Agent",
                Handoffs.defaultHandoffToolName("Support Agent"));
        assertEquals("transfer_to_triage", Handoffs.defaultHandoffToolName("triage"));
    }

    @Test
    void descriptionAlwaysKeepsTheTrailingSentence() {
        assertEquals("Handoff to the triage agent to handle the request. ",
                Handoffs.defaultHandoffToolDescription("triage", null));
        assertEquals("Handoff to the triage agent to handle the request. Billing only.",
                Handoffs.defaultHandoffToolDescription("triage", "Billing only."));
    }

    @Test
    void defaultHandoffTargetsTheAgentAndExposesAnObjectSchema() {
        Agent agent = Agent.builder("triage").build();
        Agent.Handoff handoff = Handoffs.getHandoff(agent);
        assertEquals("triage", handoff.target());
        assertEquals("transfer_to_triage", handoff.spec().name());
        assertEquals("object", handoff.spec().inputSchema().get("type").asText());
    }

    @Test
    void existingHandoffsAreReturnedUnchanged() {
        Agent.Handoff handoff = new Agent.Handoff("custom", "desc", "target");
        assertSame(handoff, Handoffs.getHandoff(handoff));
    }

    @Test
    void defaultHandoffCarriesTheSuppliedFilter() {
        Agent agent = Agent.builder("triage").build();
        List<io.agenticbox.Model.Item> passed = List.of();
        Agent.HistoryFilter filter = history -> history;
        Agent.Handoff handoff = Handoffs.defaultHandoff(agent, filter);
        assertSame(filter, handoff.filter());
        assertEquals(passed, handoff.filter().apply(passed));
    }

    @Test
    void inputDataDefaultsToEmptyItemLists() {
        Handoffs.HandoffInputData data = Handoffs.HandoffInputData.of("hello");
        assertEquals(new Handoffs.HandoffInputData.InputHistory.Text("hello"), data.inputHistory());
        assertTrue(data.preHandoffItems().isEmpty());
        assertTrue(data.newItems().isEmpty());
    }

    @Test
    void itemHistoryIsDefensivelyCopied() {
        var items = new Handoffs.HandoffInputData.InputHistory.Items(List.of("a"));
        Handoffs.HandoffInputData data = new Handoffs.HandoffInputData(items, List.of("pre"),
                List.of("new"), null);
        assertEquals(List.of("a"), items.value());
        assertEquals(List.of("pre"), data.preHandoffItems());
        assertEquals(List.of("new"), data.newItems());
    }

    @Test
    void cloneWithKeepsValuesForNullOverrides() {
        Agent.Handoff handoff = Handoffs.getHandoff(Agent.builder("billing").build());
        Agent.Handoff same = handoff.cloneWith(null, null, null, null, null);
        assertEquals(handoff, same);

        Agent.Handoff retargeted = handoff.cloneWith(null, "support", null, null, null);
        assertEquals("support", retargeted.target());
        assertEquals(handoff.spec(), retargeted.spec());
    }

}
