package io.agenticbox.runner;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Pins the server-side delta bookkeeping in {@link ServerConversationTracker}, mirroring the
 * reference's {@code ServerConversationTracker} unit behaviour: the first turn sends its whole input,
 * later turns send only what the server has not seen, and priming from a resumed state suppresses
 * everything a saved response already produced.
 */
class ServerConversationTrackerTest {

    private static Model.Item user(String text) {
        return Model.Item.user(text);
    }

    private static Model.Item text(String text) {
        return Model.Item.assistant(json(text));
    }

    private static Model.Item call(String id, String name) {
        return Model.Response.call(id, name, json(Map.of()));
    }

    private static Model.Item result(String id, String name, String output) {
        return new Model.Item(Model.Kind.TOOL_RESULT, id, name, json(output));
    }

    /** A {@code tool_search_output} whose payload carries SDK-owned bookkeeping when given one. */
    private static Model.Item toolSearchOutput(String agentName, List<String> mcpToolNames) {
        var node = (com.fasterxml.jackson.databind.node.ObjectNode) json(
                new java.util.LinkedHashMap<String, Object>() {{
                    put("type", "tool_search_output");
                    put("callId", "ts-1");
                    put("execution", "server");
                    put("tools", List.of(Map.of("type", "mcp", "server_label", "github")));
                }});
        if (agentName != null) node.put("toolSearchAgentName", agentName);
        if (mcpToolNames != null) node.set("toolSearchMcpToolNames", json(mcpToolNames));
        return new Model.Item(Model.Kind.OTHER, null, null, node);
    }

    private static Model.Item shiftServerLabel(Model.Item item, String serverLabel) {
        var copy = (com.fasterxml.jackson.databind.node.ObjectNode) item.data().deepCopy();
        var tools = (com.fasterxml.jackson.databind.node.ArrayNode) copy.get("tools");
        ((com.fasterxml.jackson.databind.node.ObjectNode) tools.get(0)).put("server_label",
                serverLabel);
        return new Model.Item(item.kind(), item.id(), item.name(), copy);
    }

    @Test
    void theOwnerIsTheSingleContinuationKindTheCallerSupplied() {
        var conversation = ServerConversationTracker.getServerConversationOwner("conv-1", null);
        assertEquals(ServerConversationTracker.OwnerType.CONVERSATION, conversation.type());
        assertEquals("conv-1", conversation.id());

        var previous = ServerConversationTracker.getServerConversationOwner(null, "resp-1");
        assertEquals(ServerConversationTracker.OwnerType.PREVIOUS_RESPONSE, previous.type());
        assertEquals("resp-1", previous.id());

        assertNull(ServerConversationTracker.getServerConversationOwner(null, null),
                "without a continuation kind the local history is sent in full");
        assertNull(ServerConversationTracker.getServerConversationOwner("conv-1", "resp-1"),
                "supplying both continuation kinds is ambiguous");
    }

    @Test
    void theResumeBoundaryAcknowledgesEveryResponseForAConversationAndOnlyIdentifiedOnesOtherwise() {
        var responses = List.of(
                new Model.Response(List.of(text("a")), new Model.Usage(1, 1, 1),
                        null, null, null, null),
                new Model.Response(List.of(text("b")), new Model.Usage(1, 1, 1),
                        "resp-2", null, null, null));

        var conversation = ServerConversationTracker.getResumeResponseBoundary(responses, "conv-1");
        assertEquals("resp-2", conversation.latestResponseId());
        assertEquals(1, conversation.acknowledgingResponseIndex());

        var chained = ServerConversationTracker.getResumeResponseBoundary(responses, null);
        assertEquals("resp-2", chained.latestResponseId());
        assertEquals(1, chained.acknowledgingResponseIndex(),
                "a previous-response chain only acknowledges responses carrying an id");
    }

    @Test
    void theFirstTurnDeliversTheWholeInputAndLaterTurnsDeliverOnlyTheDelta() {
        var tracker = new ServerConversationTracker("conv-1", null);
        var input = List.of(user("go"));
        var call = call("c1", "publish");

        var first = tracker.prepareInput(input, List.of());
        assertEquals(input, first, "the first turn sends the turn input");
        tracker.markInputAsSent(first);

        var serverResponse = new Model.Response(List.of(call, text("calling")),
                new Model.Usage(1, 2, 1), "resp-1", null, null, null);
        tracker.trackServerItems(serverResponse);

        var delta = tracker.prepareInput(input,
                List.of(input.get(0), call, result("c1", "publish", "out")));
        assertEquals(List.of(result("c1", "publish", "out")), delta,
                "only the locally produced result is new; sent input and echoed items stay off the wire");
        assertTrue(tracker.sentInitialInput());
    }

    @Test
    void undeliveredInitialInputIsRequeuedUntilTheCallerMarksItSent() {
        var tracker = new ServerConversationTracker("conv-1", null);
        var input = List.of(user("go"));

        assertEquals(input, tracker.prepareInput(input, List.of()));
        assertEquals(input, tracker.prepareInput(input, List.of()),
                "input that was never marked delivered is re-queued before anything else");

        tracker.markInputAsSent(input);
        assertEquals(List.of(), tracker.prepareInput(input, List.of()));
    }

    @Test
    void markingPreparedItemsSentAlsoCoversTheirSources() {
        var tracker = new ServerConversationTracker(null, "resp-1");
        var input = List.of(user("go"));
        tracker.prepareInput(input, List.of());
        tracker.markInputAsSent(input);

        // A retried turn must not resend what an earlier attempt already delivered.
        assertEquals(List.of(), tracker.prepareInput(input, List.of()));
    }

    @Test
    void aPreviousResponseChainAdvancesThroughTheTrackedResponseId() {
        var tracker = new ServerConversationTracker(null, null);
        assertEquals(Optional.empty(), tracker.previousResponseId());

        tracker.trackServerItems(new Model.Response(List.of(text("first")),
                new Model.Usage(1, 1, 1), "resp-1", null, null, null));
        assertEquals(Optional.of("resp-1"), tracker.previousResponseId());

        tracker.trackServerItems(new Model.Response(List.of(text("second")),
                new Model.Usage(1, 1, 1), "resp-2", null, null, null));
        assertEquals(Optional.of("resp-2"), tracker.previousResponseId());
    }

    @Test
    void aConversationKeepsItsIdInsteadOfChainingResponseIds() {
        var tracker = new ServerConversationTracker("conv-1", null);
        tracker.trackServerItems(new Model.Response(List.of(text("first")),
                new Model.Usage(1, 1, 1), "resp-1", null, null, null));
        assertEquals(Optional.empty(), tracker.previousResponseId(),
                "a conversation advances by conversation id, not by response id");
    }

    @Test
    void primingFromAResumedStateSuppressesEverythingAlreadyProduced() {
        var tracker = new ServerConversationTracker(null, "resp-old");
        var input = List.of(user("go"));
        var call = call("c1", "publish");
        var savedResponse = new Model.Response(List.of(call), new Model.Usage(1, 1, 1),
                "resp-new", null, null, null);
        var generated = new ArrayList<>(input);
        generated.add(call);

        tracker.primeFromState(input, generated, List.of(savedResponse));

        assertEquals(List.of(), tracker.prepareInput(input, generated),
                "input and echoed items were delivered before the checkpoint");
        assertTrue(tracker.sentInitialInput());

        var resumedDelta = tracker.prepareInput(input, List.of(result("c1", "publish", "out")));
        assertEquals(List.of(result("c1", "publish", "out")), resumedDelta);
        assertEquals("resp-new", tracker.previousResponseId().orElseThrow());
    }

    @Test
    void correlationCountsAreCountedAndConsumedOncePerCall() {
        var counts = new java.util.LinkedHashMap<String, Integer>();
        var correlation = new io.agenticbox.runner.ToolResultCorrelation.Correlation("TOOL_RESULT", "c1");

        assertFalse(ServerConversationTracker.consumeCorrelationCount(counts, correlation),
                "nothing has been counted yet");
        ServerConversationTracker.incrementCorrelationCount(counts, correlation);
        assertTrue(ServerConversationTracker.consumeCorrelationCount(counts, correlation));
        assertFalse(ServerConversationTracker.consumeCorrelationCount(counts, correlation),
                "each acknowledged call answers exactly one local result");
    }

    @Test
    void theServerItemKeySeparatesKindsAndIdentities() {
        assertEquals(ServerConversationTracker.getServerItemKey(user("go")),
                ServerConversationTracker.getServerItemKey(user("go")));
        assertNotEquals(ServerConversationTracker.getServerItemKey(call("c1", "publish")),
                ServerConversationTracker.getServerItemKey(result("c2", "publish", "out")));
        assertNotEquals(ServerConversationTracker.getServerItemKey(result("c1", "publish", "out")),
                ServerConversationTracker.getServerItemKey(result("c1", "publish", "other")),
                "the key is the whole item, so a different payload is a different item");
    }

    @Test
    void theServerItemKeyIgnoresSdkOwnedToolSearchBookkeeping() {
        var plain = toolSearchOutput(null, null);
        var annotated = toolSearchOutput("scout", List.of("github.search"));

        assertEquals(ServerConversationTracker.getServerItemKey(plain),
                ServerConversationTracker.getServerItemKey(annotated),
                "provider bookkeeping is not part of what the server was given");

        var otherServer = toolSearchOutput("scout", List.of("github.search"));
        assertNotEquals(ServerConversationTracker.getServerItemKey(annotated),
                ServerConversationTracker.getServerItemKey(
                        shiftServerLabel(otherServer, "reporting")),
                "the provider payload itself still separates items");
    }

    @Test
    void primingMarksResultsForCallsTheServerAlreadyAnswered() {
        var tracker = new ServerConversationTracker("conv-1", null);
        var input = List.of(user("go"));
        var call = call("c1", "publish");
        var answered = new Model.Response(List.of(call), new Model.Usage(1, 1, 1),
                "resp-1", null, null, null);
        var followUp = new Model.Response(List.of(text("thinking")), new Model.Usage(1, 1, 1),
                "resp-2", null, null, null);
        var generated = new ArrayList<>(input);
        generated.add(call);
        var localResult = result("c1", "publish", "out");

        generated.add(localResult);
        tracker.primeFromState(input, generated, List.of(answered, followUp));

        assertEquals(List.of(), tracker.prepareInput(input, List.of(localResult)),
                "the superseded response answered this call, so its result already reached the server");
    }

    @Test
    void primingKeepsResultsForCallsOnlyTheAcknowledgingResponseOpened() {
        var tracker = new ServerConversationTracker("conv-1", null);
        var input = List.of(user("go"));
        var first = new Model.Response(List.of(text("thinking")), new Model.Usage(1, 1, 1),
                "resp-1", null, null, null);
        var call = call("c2", "publish");
        var latest = new Model.Response(List.of(call), new Model.Usage(1, 1, 1),
                "resp-2", null, null, null);
        var generated = new ArrayList<>(input);
        generated.add(call);
        var localResult = result("c2", "publish", "out");

        generated.add(localResult);
        tracker.primeFromState(input, generated, List.of(first, latest));

        assertEquals(List.of(localResult), tracker.prepareInput(input, List.of(localResult)),
                "the latest response still owns its call, so the local result must be delivered");
    }

    @Test
    void primingWithoutResponsesKeepsTheInputPending() {
        var tracker = new ServerConversationTracker(null, "resp-old");
        var input = List.of(user("go"));
        tracker.primeFromState(input, List.of(), List.of());
        assertFalse(tracker.sentInitialInput());
        assertEquals(input, tracker.prepareInput(input, List.of()));
    }

    @Test
    void supplementalResultsForAlreadyPreparedCallsAreDropped() {
        var tracker = new ServerConversationTracker("conv-1", null);
        var input = List.of(user("go"));
        tracker.prepareInput(input, List.of());
        tracker.markInputAsSent(input);

        var preparedResult = result("c1", "publish", "out");
        var duplicate = result("c1", "publish", "out");
        var other = result("c2", "publish", "other");

        var withSupplemental = tracker.prepareInput(input, List.of(preparedResult),
                List.of(duplicate, other), List.of());

        assertEquals(List.of(preparedResult, other), withSupplemental,
                "a supplemental copy of an already prepared call result is deduplicated by call id");
    }
}
