package io.agenticbox;

import static io.agenticbox.Agent.json;
import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.of;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.memory.MemorySession;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * A session-history transaction is applied as a single operation, so retrying it cannot write the
 * same history twice, and a replacement refuses a suffix that no longer matches.
 */
class SessionHistoryTransactionApplyTest {
    private static final Model.ToolSpec MEASURE =
            new Model.ToolSpec("measure", "Measure", Agent.objectSchema());

    @Test
    void anAppendTransactionIsIdempotent() {
        var session = new Session.Memory("session-1", List.of(Model.Item.user("hi")));
        var transaction = new HistoryTransaction.AppendItems(List.of(Model.Item.assistant(json("ok"))));

        session.applyHistoryTransaction("op-1", transaction);
        session.applyHistoryTransaction("op-1", transaction);

        assertEquals(2, session.getItems().size(), "the answer was appended once");
        assertEquals("ok", session.getItems().get(1).data().asText());
    }

    @Test
    void aReplacementTransactionSwapsTheSuffixOnce() {
        var session = new Session.Memory("session-1",
                List.of(Model.Item.user("hi"), Model.Item.assistant(json("old"))));
        var transaction = new HistoryTransaction.ReplaceSuffix(
                List.of(Model.Item.assistant(json("old"))),
                List.of(Model.Item.assistant(json("new"))));

        session.applyHistoryTransaction("op-2", transaction);
        session.applyHistoryTransaction("op-2", transaction);

        assertEquals(2, session.getItems().size());
        assertEquals("new", session.getItems().get(1).data().asText());
    }

    @Test
    void aReplacementRefusesASuffixThatNoLongerMatches() {
        var session = new Session.Memory("session-1", List.of(Model.Item.assistant(json("changed"))));
        var transaction = new HistoryTransaction.ReplaceSuffix(
                List.of(Model.Item.assistant(json("expected"))),
                List.of(Model.Item.assistant(json("new"))));

        var failure = assertThrows(IllegalStateException.class,
                () -> session.applyHistoryTransaction("op-3", transaction));

        assertTrue(failure.getMessage().contains("suffix no longer matches"), failure.getMessage());
        assertEquals(1, session.getItems().size(), "the history is untouched");
    }

    @Test
    void reusingAnOperationIdForAnotherTransactionIsRejected() {
        var session = new Session.Memory("session-1", List.of(Model.Item.user("hi")));

        session.applyHistoryTransaction("op-4", new HistoryTransaction.AppendItems(
                List.of(Model.Item.assistant(json("one")))));

        assertThrows(IllegalStateException.class, () -> session.applyHistoryTransaction("op-4",
                new HistoryTransaction.AppendItems(List.of(Model.Item.assistant(json("two"))))));
    }

    @Test
    void aToolRunKeepsItsTranscriptInTheSession() {
        var tool = new Agent.Tool(MEASURE, (ctx, args) -> json(6));
        var turns = new AtomicInteger();
        var agent = Agent.builder("writer").action(tool).model(request ->
                turns.getAndIncrement() == 0
                        ? of(call("call_1", "measure", json(Map.of())))
                        : text("six")).build();
        var session = new MemorySession();

        var result = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("Count")), session));

        assertEquals("six", result.finalOutput().asText());
        assertEquals(4, session.getItems().size(),
                "input, call, result and answer all reached the session");
    }
}
