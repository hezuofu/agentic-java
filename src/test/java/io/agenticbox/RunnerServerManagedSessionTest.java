package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import io.agenticbox.memory.LegacySessionAdapter;
import io.agenticbox.memory.MemorySession;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Pins the session side of a server-managed conversation: the stored history is not replayed into
 * the model and not folded into the frame, only the turn delta reaches the API, and a callback that
 * drops the delta cannot make the turn vanish.
 */
class RunnerServerManagedSessionTest {

    /** Minimal recording model: replies with text and remembers what it was asked. */
    private static final class Recording implements Model {
        private final List<List<Model.Item>> histories = new ArrayList<>();

        @Override public Response respond(Request request) {
            histories.add(request.history());
            return Response.text("reply-" + histories.size());
        }
    }

    private static Agent agent(Model model) {
        return Agent.builder("assistant").model(model).build();
    }

    @Test
    void storedHistoryIsNotReplayedForAServerManagedConversation() {
        var stored = new MemorySession("session", List.of(Model.Item.user("previous")));
        var histories = new ArrayList<List<Model.Item>>();
        var model = new Recording();
        var runner = new Runner(List.of(agent(model)));
        var seenHistoryArgs = new ArrayList<List<Model.Item>>();

        runner.run("assistant", List.of(Model.Item.user("next")),
                new Runner.Options(10, LegacySessionAdapter.of(stored), null, null,
                        (history, input) -> {
                            seenHistoryArgs.add(history);
                            return new ArrayList<>() {{ addAll(history); addAll(input); }};
                        },
                        null, "conv-1"));

        assertEquals(List.of(), seenHistoryArgs.get(0),
                "a server-managed run does not hand the stored history to the input callback");
        assertEquals(1, model.histories.get(0).size(),
                "the API receives the turn delta, not the stored history plus the delta");
        assertEquals("next", model.histories.get(0).get(0).data().asText());
    }

    @Test
    void theSameSessionKeepsReplayingHistoryWithoutAServerOwner() {
        var stored = new MemorySession("session", List.of(Model.Item.user("previous")));
        var model = new Recording();
        var runner = new Runner(List.of(agent(model)));
        var seenHistoryArgs = new ArrayList<List<Model.Item>>();

        runner.run("assistant", List.of(Model.Item.user("next")),
                new Runner.Options(10, LegacySessionAdapter.of(stored), null, null,
                        (history, input) -> {
                            seenHistoryArgs.add(history);
                            return new ArrayList<>() {{ addAll(history); addAll(input); }};
                        },
                        null, null));

        assertEquals(1, seenHistoryArgs.get(0).size(),
                "a local run still replays the stored history through the callback");
        assertEquals(2, model.histories.get(0).size());
    }

    @Test
    void aCallbackThatDropsTheDeltaCannotEmptyTheTurn() {
        var stored = new MemorySession("session", List.of(Model.Item.user("previous")));
        var model = new Recording();
        var runner = new Runner(List.of(agent(model)));

        var result = runner.run("assistant", List.of(Model.Item.user("next")),
                new Runner.Options(10, LegacySessionAdapter.of(stored), null, null,
                        (history, input) -> List.of(), null, "conv-1"));

        assertInstanceOf(Runner.Completed.class, result);
        assertEquals(1, model.histories.get(0).size(),
                "the original turn input is restored instead of losing the API delta");
        assertEquals("next", model.histories.get(0).get(0).data().asText());
    }
}
