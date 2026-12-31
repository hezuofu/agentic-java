package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Mirrors the streamed-run result object in the reference runner. */
class StreamedRunResultTest {

    private static Agent agent(Model model) {
        return Agent.builder("writer").model(model).build();
    }

    @Test
    void eventsStreamInOrderAndAwaitReturnsTheResult() throws Exception {
        Agent agent = agent(request -> Model.Response.text("Hello stream"));
        Runner runner = new Runner(List.of(agent));

        StreamedRunResult run = StreamedRunResult.start(runner, "writer", "hi");
        List<Runner.Event> events = run.events();
        Runner.Result result = run.await();

        assertTrue(run.isDone());
        assertNotNull(run.result());
        assertInstanceOf(Runner.Completed.class, result);
        assertTrue(events.size() >= 2, "expected at least start and completion events");
        assertEquals(Runner.EventType.START, events.get(0).type());
        assertEquals("Hello stream",
            assertInstanceOf(Runner.Completed.class, result).finalOutput().asText());
    }

    @Test
    void failuresSurfaceThroughAwaitInsteadOfBeingSwallowed() {
        Agent agent = agent(request -> {
            throw new IllegalStateException("model exploded");
        });
        Runner runner = new Runner(List.of(agent));

        StreamedRunResult run = StreamedRunResult.start(runner, "writer", "hi");
        run.events();

        RunException error = assertThrows(RunException.class, run::await);
        assertTrue(error.getMessage() != null && !error.getMessage().isBlank(),
            "the run failure must carry a message, got: " + error.getMessage());
    }

    @Test
    void aSingleUserMessageIsTheDefaultInput() throws Exception {
        Agent agent = agent(request -> {
            assertEquals("hi", request.history().get(0).data().asText());
            return Model.Response.text("ok");
        });
        Runner runner = new Runner(List.of(agent));
        assertEquals("ok", assertInstanceOf(Runner.Completed.class,
            StreamedRunResult.start(runner, "writer", "hi").await()).finalOutput().asText());
    }
}
