package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.model.CompletedResponse;
import io.agenticbox.model.ModelSettings;
import io.agenticbox.model.StreamEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RunnerModelProtocolTest {

    private static Model.ToolSpec toolSpec() {
        return new Model.ToolSpec("review", "review", Agent.objectSchema());
    }

    @Test
    void typedSettingsAndPreviousResponseIdAdvanceAcrossTurns() {
        var requests = new ArrayList<Model.Request>();
        var settings = ModelSettings.builder().temperature(0.2).maxTokens(120).build();
        var agent = Agent.builder("writer")
                .settings(settings)
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(List.of(call("call-1", "review", Agent.objectSchema())),
                                new Model.Usage(1, 1, 1), "response-1", "request-1", null, null);
                    }
                    return new Model.Response(List.of(Model.Item.assistant(Agent.json("done"))),
                            new Model.Usage(1, 2, 1), "response-2", "request-2", null, null);
                })
                .action(new Agent.Tool(toolSpec(), (context, arguments) -> Agent.json("ok")))
                .build();

        var result = assertInstanceOf(Runner.Completed.class, new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(3, null, null, null, null, "response-0", null)));

        assertEquals("done", result.finalOutput().asText());
        assertEquals("response-0", requests.get(0).previousResponseId());
        assertEquals("response-1", requests.get(1).previousResponseId());
        assertNull(requests.get(0).conversationId());
        assertEquals(0.2, requests.get(0).settings().get("temperature").asDouble());
        assertEquals(120, requests.get(0).settings().get("maxTokens").asInt());
        assertEquals(4, result.newItems().size());
    }

    @Test
    void conversationIdDoesNotSwitchToResponseIdChaining() {
        var previousIds = new ArrayList<String>();
        var conversationIds = new ArrayList<String>();
        var agent = Agent.builder("writer")
                .model(request -> {
                    previousIds.add(request.previousResponseId());
                    conversationIds.add(request.conversationId());
                    if (previousIds.size() == 1) return Model.Response.of(call("c1", "review", Agent.objectSchema()));
                    return text("done");
                })
                .action(new Agent.Tool(toolSpec(), (context, arguments) -> Agent.json("ok")))
                .build();

        new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(3, null, null, null, null, null, "conversation-1"));

        assertEquals(java.util.Arrays.asList(null, null), previousIds);
        assertEquals(List.of("conversation-1", "conversation-1"), conversationIds);
    }

    @Test
    void consumesNativeResponseDoneAndPublishesRawAndTextEvents() {
        var output = Agent.json(List.of(Map.of("kind", "ASSISTANT", "data", "hello")));
        var usage = Agent.json(Map.of("input_tokens", 3, "output_tokens", 2));
        var completed = new CompletedResponse("response-1", "request-1", usage,
                Agent.json(Map.of("raw", true)), output);
        var streamEvents = new ArrayList<Runner.Event>();
        var model = new Model.Streaming() {
            @Override public Response respond(Request request) { throw new AssertionError(); }

            @Override
            public Iterable<StreamEvent> getStreamedResponse(Request request) {
                return List.of(new StreamEvent.ResponseStarted(null),
                        new StreamEvent.OutputTextDelta("item-1", "hello", null),
                        new StreamEvent.ResponseCompleted(completed, null));
            }
        };
        var agent = Agent.builder("writer").model(model).build();

        var result = assertInstanceOf(Runner.Completed.class, new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(1, null, null, streamEvents::add)));

        assertEquals("hello", result.finalOutput().asText());
        assertEquals(5, result.usage().totalTokens());
        assertEquals(1, streamEvents.stream().filter(e -> e.type() == Runner.EventType.TEXT_DELTA).count());
        assertEquals(3, streamEvents.stream().filter(e -> e.type() == Runner.EventType.RAW_MODEL).count());
        assertEquals("response_done", streamEvents.stream()
                .filter(e -> e.type() == Runner.EventType.RAW_MODEL)
                .reduce((first, second) -> second).orElseThrow().modelEvent().type());
    }

    @Test
    void nativeStreamMustEndWithResponseDone() {
        var model = new Model.Streaming() {
            @Override public Response respond(Request request) { throw new AssertionError(); }

            @Override
            public Iterable<StreamEvent> getStreamedResponse(Request request) {
                return List.of(new StreamEvent.ResponseStarted(null));
            }
        };
        var agent = Agent.builder("writer").model(model).build();

        var failure = assertThrows(RunException.class, () -> new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(1, null, null, event -> {})));

        assertEquals(RunException.Kind.PROTOCOL, failure.kind());
    }

    @Test
    void nativeEventsVetoRetryAfterFailure() {
        var attempts = new AtomicInteger();
        var failing = new Model.Streaming() {
            @Override public Response respond(Request request) { throw new AssertionError(); }

            @Override
            public Iterable<StreamEvent> getStreamedResponse(Request request) {
                attempts.incrementAndGet();
                return () -> new Iterator<>() {
                    private boolean emitted;

                    @Override public boolean hasNext() {
                        if (emitted) throw new RuntimeException("provider failure");
                        return true;
                    }

                    @Override public StreamEvent next() {
                        emitted = true;
                        return new StreamEvent.OutputTextDelta("item-1", "partial", null);
                    }
                };
            }
        };
        var agent = Agent.builder("writer").model(failing).build();
        var runner = new Runner(List.of(agent), null, null, new Runner.Retry(3, error -> true), null);

        var failure = assertThrows(RunException.class, () -> runner.run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(1, null, null, event -> {})));

        assertEquals(RunException.Kind.MODEL, failure.kind());
        assertEquals(1, attempts.get());
    }

    @Test
    void checkpointRestoresLatestPreviousResponseId() {
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(List.of(call("approve-1", "review", Agent.objectSchema())),
                                new Model.Usage(1, 0, 0), "response-before-pause", null, null, null);
                    }
                    return text("approved");
                })
                .action(new Agent.Tool(toolSpec(), (context, arguments) -> Agent.json("ok"),
                        (context, arguments) -> true, null, null, null))
                .build();
        var durable = new Runner.DurableApprovals("continuation-test", new CheckpointStore.Memory());
        var runner = new Runner(List.of(agent), null, null, new Runner.Retry(1, error -> false), null, durable);
        var paused = assertInstanceOf(Runner.Paused.class, runner.run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(2, null, null, null, null, "response-initial", null)));

        var resumed = assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), true, null, null, null));

        assertEquals("approved", resumed.finalOutput().asText());
        assertEquals("response-initial", requests.get(0).previousResponseId());
        assertEquals("response-before-pause", requests.get(1).previousResponseId());
    }
}
