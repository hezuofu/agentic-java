package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.runner.RunErrorHandlerResult;
import io.agenticbox.runner.RunErrorHandlers;
import io.agenticbox.runner.RunErrorKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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

    @Test
    void streamingKeepsPerRunErrorHandlersAndTheCallerEventSink() throws Exception {
        Agent agent = Agent.builder("writer").model(req -> Model.Response.text("not an object"))
                .outputSchema(Agent.json(Map.of("type", "object"))).build();
        Runner runner = new Runner(List.of(agent));
        var observed = new ArrayList<Runner.Event>();
        var recovered = Agent.json(Map.of("title", "Recovered"));
        var options = new Runner.Options(10, null, null, observed::add).errorHandlers(
                RunErrorHandlers.builder().on(RunErrorKind.INVALID_FINAL_OUTPUT,
                        input -> RunErrorHandlerResult.of(recovered)).build());

        var streamed = runner.runStreamed("writer", List.of(Model.Item.user("hi")), options);
        var events = streamed.events();

        assertEquals(recovered, assertInstanceOf(Runner.Completed.class, streamed.await()).finalOutput());
        assertEquals(events, observed);
        assertSame(options.cancellation(), streamed.cancellation());
    }

    @Test
    void workerErrorsSurfaceThroughAwait() {
        var failure = new AssertionError("worker failed");
        Runner runner = new Runner(List.of(agent(request -> { throw failure; })));
        var streamed = runner.runStreamed("writer", "hi");

        assertSame(failure, assertThrows(AssertionError.class, streamed::await));
    }
}
