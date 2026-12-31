package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Model;
import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The item-shaping rules the reference applies to a model payload: keep everything after the last
 * compaction item, and drop tool calls and results that no longer pair up — including the
 * programmatic and hosted families the legacy item vocabulary never carried.
 */
class AgentInputItemsTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static List<String> types(List<JsonNode> items) {
        var types = new ArrayList<String>();
        for (JsonNode item : items) types.add(item.path("type").asText() + ":" + item.path("callId").asText(""));
        return types;
    }

    private static Set<Integer> all(int size) {
        var indexes = new LinkedHashSet<Integer>();
        for (int index = 0; index < size; index++) indexes.add(index);
        return indexes;
    }

    @Test
    void theCompactionBoundaryStartsAtTheLastCompactionItem() {
        var items = List.of(
                json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"old\"}"),
                json("{\"type\":\"compaction\",\"encrypted_content\":\"first\"}"),
                json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"mid\"}"),
                json("{\"type\":\"compaction\",\"encrypted_content\":\"second\"}"),
                json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"new\"}"));

        var trimmed = AgentInputItems.trimToLatestCompaction(items);

        assertEquals(2, trimmed.size());
        assertEquals("second", trimmed.get(0).path("encrypted_content").asText());
        assertEquals("new", trimmed.get(1).path("content").asText());
    }

    @Test
    void aPayloadWithoutACompactionItemIsReturnedUnchanged() {
        var items = List.of(json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"a\"}"));

        assertSame(items, AgentInputItems.trimToLatestCompaction(items));
        assertTrue(AgentInputItems.trimToLatestCompaction(List.<JsonNode>of()).isEmpty());
    }

    @Test
    void aLegacyOtherItemCountsAsCompactionWhenItCarriesTheType() {
        var legacy = new Model.Item(Model.Kind.OTHER, null, null,
                json("{\"type\":\"compaction\",\"encrypted_content\":\"opaque\"}"));

        assertTrue(AgentInputItems.isCompactionItem(legacy));
        assertTrue(AgentInputItems.isCompactionItem(
                new ModelItem.CompactionItem("cmp_1", "opaque", "summary", null)));
        assertFalse(AgentInputItems.isCompactionItem(Model.Item.user("plain")));
    }

    @Test
    void aMatchedPairAndItsReasoningSurvive() {
        var items = List.of(
                json("{\"type\":\"reasoning\",\"id\":\"rs_1\"}"),
                json("{\"type\":\"function_call\",\"callId\":\"c1\",\"name\":\"lookup\"}"),
                json("{\"type\":\"function_call_result\",\"callId\":\"c1\",\"name\":\"lookup\"}"));

        assertEquals(items, AgentInputItems.dropOrphanToolCalls(items, all(items.size())));
    }

    @Test
    void theReasoningThatLeadsIntoADroppedCallGoesWithIt() {
        var items = List.of(
                json("{\"type\":\"reasoning\",\"id\":\"rs_1\"}"),
                json("{\"type\":\"function_call\",\"callId\":\"c1\",\"name\":\"lookup\"}"),
                json("{\"type\":\"message\",\"role\":\"user\",\"content\":\"go\"}"));

        var pruned = AgentInputItems.dropOrphanToolCalls(items, all(items.size()));

        assertEquals(List.of("message:"), types(pruned));
    }

    @Test
    void aPendingHostedShellCallIsNotAnOrphan() {
        var pending = json("{\"type\":\"shell_call\",\"callId\":\"sh_1\",\"action\":{\"commands\":[]}}");
        var done = json("{\"type\":\"shell_call\",\"callId\":\"sh_2\",\"status\":\"completed\","
                + "\"action\":{\"commands\":[]}}");
        var items = List.of(pending, done);

        var pruned = AgentInputItems.dropOrphanToolCalls(items, all(items.size()));

        assertEquals(List.of("shell_call:sh_1"), types(pruned),
                "only the call still waiting for its output stays");
    }

    @Test
    void aProgramKeepsTheItemsItStillOwns() {
        var call = json("{\"type\":\"function_call\",\"callId\":\"c1\",\"name\":\"lookup\","
                + "\"caller\":{\"type\":\"program\",\"callerId\":\"p1\"}}");
        var result = json("{\"type\":\"function_call_result\",\"callId\":\"c1\",\"name\":\"lookup\","
                + "\"caller\":{\"type\":\"program\",\"callerId\":\"p1\"}}");
        var program = json("{\"type\":\"program\",\"callId\":\"p1\",\"code\":\"x\",\"fingerprint\":\"fp\"}");
        var items = List.of(program, call, result);

        var pruned = AgentInputItems.dropOrphanToolCalls(items, all(items.size()));

        assertEquals(items, pruned, "a live program and its owned pair stay together");
    }

    @Test
    void anOrphanProgramDropsTheItemsItOwned() {
        var program = json("{\"type\":\"program\",\"callId\":\"p1\",\"code\":\"x\",\"fingerprint\":\"fp\"}");
        var ownedCall = json("{\"type\":\"function_call\",\"callId\":\"c1\",\"name\":\"lookup\","
                + "\"caller\":{\"type\":\"program\",\"callerId\":\"p1\"}}");
        var unownedResult = json("{\"type\":\"function_call_result\",\"callId\":\"c1\","
                + "\"name\":\"lookup\"}");
        var items = List.of(program, ownedCall, unownedResult);

        var pruned = AgentInputItems.dropOrphanToolCalls(items, all(items.size()));

        assertEquals(List.of("function_call_result:c1"), types(pruned),
                "the unowned result has no owner to follow; results are never dropped on their own");
    }

    @Test
    void aProgramOutputWithoutItsProgramIsDropped() {
        var orphanOutput = json("{\"type\":\"program_output\",\"callId\":\"p9\"}");
        var program = json("{\"type\":\"program\",\"callId\":\"p1\",\"code\":\"x\",\"fingerprint\":\"fp\"}");
        var output = json("{\"type\":\"program_output\",\"callId\":\"p1\"}");
        var items = List.of(orphanOutput, program, output);

        var pruned = AgentInputItems.dropOrphanToolCalls(items, all(items.size()));

        assertEquals(List.of("program:p1", "program_output:p1"), types(pruned));
    }

    @Test
    void aClientToolSearchPairSurvivesAndAnOrphanOutputGoes() {
        var call = json("{\"type\":\"tool_search_call\",\"callId\":\"ts_1\",\"arguments\":{}}");
        var output = json("{\"type\":\"tool_search_output\",\"callId\":\"ts_1\",\"tools\":[]}");
        var orphan = json("{\"type\":\"tool_search_output\",\"callId\":\"ts_9\",\"tools\":[]}");
        var items = List.of(call, output, orphan);

        var pruned = AgentInputItems.dropOrphanToolCalls(items, all(items.size()));

        assertEquals(List.of("tool_search_call:ts_1", "tool_search_output:ts_1",
                "tool_search_output:ts_9"), types(pruned),
                "only calls are pruned; an unmatched search output is left for the provider to judge");
    }

    @Test
    void rowsOutsideThePruningSetAreNeverDropped() {
        var callerCall = json("{\"type\":\"function_call\",\"callId\":\"c-in\",\"name\":\"lookup\"}");
        var sessionOrphan = json("{\"type\":\"function_call\",\"callId\":\"c-old\",\"name\":\"lookup\"}");
        var items = List.of(sessionOrphan, callerCall);

        var pruned = AgentInputItems.dropOrphanToolCalls(items, Set.of(0));

        assertEquals(List.of("function_call:c-in"), types(pruned),
                "the caller's own row is sent as given even though nothing answers it");
    }

    @Test
    void theLegacyEntryPointReachesTheSameVerdict() {
        var call = new Model.Item(Model.Kind.TOOL_CALL, "c1", "lookup", json("{}"));
        var result = new Model.Item(Model.Kind.TOOL_RESULT, "c1", "lookup", json("\"done\""));
        var orphan = new Model.Item(Model.Kind.TOOL_CALL, "c2", "lookup", json("{}"));

        assertEquals(List.of(call, result),
                SessionItems.dropOrphanToolCalls(List.of(call, result, orphan), all(3)),
                "the legacy overload reads the same protocol view and keeps the matched pair");
    }
}
