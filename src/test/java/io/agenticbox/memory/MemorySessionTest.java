package io.agenticbox.memory;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MemorySessionTest {

    private static final ObjectNode JSON = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();

    @Test void getItemsReturnsFreshCopies() {
        MemorySession session = new MemorySession("s", List.of(Model.Item.user("hi")));
        List<Model.Item> first = session.getItems();
        List<Model.Item> second = session.getItems();
        assertNotSame(first, second, "each read returns a fresh copy, not the internal list");
        assertEquals(List.of("hi"), first.stream().map(i -> i.data().asText()).toList());
    }

    @Test void getItemsWithLimitReturnsRecentItems() {
        MemorySession session = new MemorySession("s", List.of(
                Model.Item.user("one"), Model.Item.user("two"), Model.Item.user("three")));
        assertEquals(List.of("two", "three"), session.getItems(2).stream().map(i -> i.data().asText()).toList());
        assertTrue(session.getItems(0).isEmpty());
    }

    @Test void addAndPopRoundTrip() {
        MemorySession session = new MemorySession();
        session.addItems(List.of(Model.Item.user("one"), Model.Item.user("two")));
        Optional<Model.Item> popped = session.popItem();
        assertTrue(popped.isPresent());
        assertEquals("two", popped.get().data().asText());
        assertEquals(List.of("one"), session.getItems().stream().map(i -> i.data().asText()).toList());
    }

    @Test void clearSessionResetsState() {
        MemorySession session = new MemorySession("s", List.of(Model.Item.user("one")));
        apply(session, "op", new SessionHistoryTransaction.AppendItems(List.of(Model.Item.user("two"))));
        session.clearSession();
        assertTrue(session.getItems().isEmpty());
        // Operation ID is forgotten, so a retry reapplies.
        apply(session, "op", new SessionHistoryTransaction.AppendItems(List.of(Model.Item.user("two"))));
        assertEquals(1, session.getItems().size());
    }

    @Test void applyHistoryMutationsReplacesFunctionCall() {
        MemorySession session = new MemorySession("s", List.of(
                Model.Item.user("u"),
                new Model.Item(Model.Kind.TOOL_CALL, "call-1", "get_weather", JSON)));
        Model.Item replacement = new Model.Item(Model.Kind.TOOL_CALL, "call-1", "get_weather_v2", JSON);
        session.applyHistoryMutations(new SessionHistoryRewriteArgs(List.of(
                new SessionHistoryMutation.ReplaceFunctionCall("call-1", replacement))));
        List<Model.Item> items = session.getItems();
        assertEquals(2, items.size());
        assertEquals("get_weather_v2", items.get(1).name());
    }

    // ------------------------------------------------------------------
    // Transactions
    // ------------------------------------------------------------------

    @Test void appendTransactionIsIdempotentForSameOperationId() {
        MemorySession session = new MemorySession("s");
        SessionHistoryTransaction txn = new SessionHistoryTransaction.AppendItems(List.of(Model.Item.user("one")));
        apply(session, "op-1", txn);
        apply(session, "op-1", txn);
        assertEquals(1, session.getItems().size(), "replay must not re-append");
    }

    @Test void reusingOperationIdForDifferentTransactionFailsWithoutMutation() {
        MemorySession session = new MemorySession("s");
        apply(session, "op-1",
                new SessionHistoryTransaction.AppendItems(List.of(Model.Item.user("one"))));
        SessionHistoryTransaction other = new SessionHistoryTransaction.AppendItems(List.of(Model.Item.user("two")));
        assertThrows(UserError.class, () -> apply(session, "op-1", other));
        assertEquals(List.of("one"), session.getItems().stream().map(i -> i.data().asText()).toList());
    }

    @Test void replaceSuffixReplacesOnlyWhenSuffixMatches() {
        MemorySession session = new MemorySession("s", List.of(
                Model.Item.user("one"), Model.Item.user("two"), Model.Item.user("three")));
        apply(session, "op-2", new SessionHistoryTransaction.ReplaceSuffix(
                List.of(Model.Item.user("two"), Model.Item.user("three")),
                List.of(Model.Item.user("compacted"))));
        assertEquals(List.of("one", "compacted"),
                session.getItems().stream().map(i -> i.data().asText()).toList());
    }

    @Test void replaceSuffixPreconditionFailureLeavesHistoryUntouched() {
        MemorySession session = new MemorySession("s", List.of(Model.Item.user("one")));
        SessionHistoryTransaction replace = new SessionHistoryTransaction.ReplaceSuffix(
                List.of(Model.Item.user("missing")), List.of(Model.Item.user("two")));
        assertThrows(UserError.class, () -> apply(session, "op-3", replace));
        assertEquals(List.of("one"), session.getItems().stream().map(i -> i.data().asText()).toList());
    }

    @Test void blankOperationIdIsRejected() {
        MemorySession session = new MemorySession();
        assertThrows(UserError.class, () -> apply(session, "  ",
                new SessionHistoryTransaction.AppendItems(List.of(Model.Item.user("x")))));
    }

    // ------------------------------------------------------------------
    // Type guards
    // ------------------------------------------------------------------

    @Test void typeGuardsClassifyCapabilities() {
        MemorySession session = new MemorySession();
        assertTrue(Session.isSessionHistoryRewriteAwareSession(session));
        assertTrue(Session.isSessionHistoryTransactionAwareSession(session));
        assertFalse(Session.isRunContextAwareSession(session));
        assertFalse(Session.isOpenAIResponsesCompactionAwareSession(session));
        assertFalse(Session.isOpenAIResponsesCompactionOwnershipAwareSession(session));
    }

    /** Item data helper: a non-null JSON object for tool items. */
    static JsonNode data() {
        return new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
    }

    private static void apply(MemorySession session, String operationId, SessionHistoryTransaction transaction) {
        session.applyHistoryTransaction(new SessionHistoryTransactionArgs(operationId, transaction));
    }
}
