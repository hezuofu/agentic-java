package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.error.UserError;
import io.agenticbox.model.CompletedResponse;
import io.agenticbox.model.StreamEvent;
import io.agenticbox.runner.AgentToolStream;
import io.agenticbox.tool.ToolUseBehaviors;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * Agent-tool streaming parity with {@code packages/agentic/test/agentToolStreaming.test.ts}:
 * observer registration ({@code onStream} and {@code on(name, handler)} with {@code "*"}),
 * concurrency and non-fatality of observers, the pending-event budget, draining before the nested
 * result is committed, abort handling, and reattachment after a checkpoint resume.
 */
class AgentToolStreamTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static StreamEvent.ResponseCompleted completedText(String text, String id) {
        var usage = JSON.createObjectNode();
        usage.put("requests", 1);
        usage.put("inputTokens", 0);
        usage.put("outputTokens", 0);
        var item = JSON.createObjectNode();
        item.put("kind", "ASSISTANT");
        item.putNull("id");
        item.putNull("name");
        item.set("data", Agent.json(text));
        var output = JSON.createArrayNode().add(item);
        return new StreamEvent.ResponseCompleted(
                new CompletedResponse(id, "req", usage, null, output), null);
    }

    private static StreamEvent.OutputTextDelta delta(String text) {
        return new StreamEvent.OutputTextDelta(null, text, null);
    }

    private static void awaitUnchecked(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for the observer to start");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted waiting for the observer", interrupted);
        }
    }

    /** A streaming model whose events are supplied per call and whose calls are counted. */
    private static final class ScriptedStreamingModel implements Model.Streaming {
        final AtomicInteger streamCalls = new AtomicInteger();
        final AtomicInteger respondCalls = new AtomicInteger();
        private final Supplier<Iterable<StreamEvent>> events;

        ScriptedStreamingModel(Supplier<Iterable<StreamEvent>> events) {
            this.events = events;
        }

        @Override public Model.Response respond(Model.Request request) {
            respondCalls.incrementAndGet();
            return Model.Response.text("nested success");
        }

        @Override public Iterable<StreamEvent> getStreamedResponse(Model.Request request) {
            streamCalls.incrementAndGet();
            return events.get();
        }
    }

    /**
     * Produces {@code response_started}, waits for the observer to be blocked on it (as the
     * reference test does with a barrier), then emits {@code deltas} text deltas and a terminal
     * {@code response_done}. Optionally counts down {@code producerDone} once the terminal event
     * is produced.
     */
    private static Iterable<StreamEvent> gatedStream(int deltas, CountDownLatch handlerStarted,
                                                     CountDownLatch producerDone, String finalText) {
        return () -> new Iterator<>() {
            private int phase;
            private int emitted;

            @Override public boolean hasNext() {
                return phase < 2;
            }

            @Override public StreamEvent next() {
                if (phase == 0) {
                    phase = 1;
                    return new StreamEvent.ResponseStarted(null);
                }
                if (phase == 1) {
                    awaitUnchecked(handlerStarted);
                    if (emitted < deltas) return delta(String.valueOf(emitted++));
                    phase = 2;
                    if (producerDone != null) producerDone.countDown();
                    return completedText(finalText, "nested-response");
                }
                throw new NoSuchElementException();
            }
        };
    }

    /** Blocks on the first raw-model {@code response_started} event until {@code release}. */
    private static AgentToolStream.Handler blockingObserver(CountDownLatch handlerStarted,
                                                            CountDownLatch release) {
        var starts = new AtomicInteger();
        return event -> {
            if (event.event().type() != Runner.EventType.RAW_MODEL) return;
            if (!(event.event().modelEvent() instanceof StreamEvent.ResponseStarted)) return;
            if (starts.getAndIncrement() == 0) {
                handlerStarted.countDown();
                release.await(10, TimeUnit.SECONDS);
            }
        };
    }

    private static Agent parentFor(Agent.AgentTool tool) {
        return Agent.builder("parent")
                .action(tool)
                .toolUseBehavior(ToolUseBehaviors.stopOnFirstTool())
                .model(request -> Model.Response.of(call("nested-call", tool.spec().name(),
                        Agent.json(Map.of("input", "hello")))))
                .build();
    }

    private static Agent nestedAgent(Model model) {
        return Agent.builder("nested").model(model).build();
    }

    @Test
    void rejectsInvalidBacklogBudgetAtConstruction() {
        var nested = nestedAgent(request -> Model.Response.text("unused"));
        for (int budget : new int[] {0, -1, -1024}) {
            var error = assertThrows(UserError.class, () -> nested.asTool(
                    Agent.AsToolOptions.builder().onStreamMaxPendingEvents(budget).build()));
            assertEquals("onStreamMaxPendingEvents must be a positive safe integer or null.",
                    error.getMessage());
        }
    }

    @Test
    void bufferRegistryAndOverflowBudgetFollowReferenceContract() {
        var controller = new Cancellation();
        var buffer = AgentToolStream.createAgentToolStreamBuffer(7, controller);
        assertEquals(7, buffer.maxPendingEvents());
        var overflow = assertThrows(AgentToolStream.OverflowException.class, buffer::overflow);
        assertEquals("Agent tool stream backlog exceeded onStreamMaxPendingEvents=7. "
                + "Use faster handlers, increase the limit, or set it to null.", overflow.getMessage());
        assertTrue(overflow instanceof UserError);
        assertTrue(controller.isCancelled());

        var key = new Object();
        assertNull(AgentToolStream.getAgentToolStreamBuffer(key));
        AgentToolStream.setAgentToolStreamBuffer(key, buffer);
        assertSame(buffer, AgentToolStream.getAgentToolStreamBuffer(key));
        AgentToolStream.setAgentToolStreamBuffer(key, null);
        assertNull(AgentToolStream.getAgentToolStreamBuffer(key));
    }

    @Test
    void keepsToolsWithoutObserversNonStreaming() {
        var nestedModel = new ScriptedStreamingModel(
                () -> List.of(new StreamEvent.ResponseStarted(null),
                        completedText("nested success", "nested-response")));
        var nested = nestedAgent(nestedModel);
        var tool = nested.asTool(Agent.AsToolOptions.builder()
                .toolDescription("plain")
                .onStreamMaxPendingEvents(1)
                .build());
        var parent = parentFor(tool);

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(parent, nested)).run("parent", "start"));

        assertEquals("nested success", completed.finalOutput().asText());
        assertEquals(0, nestedModel.streamCalls.get(), "no observer means no streaming path");
        assertEquals(1, nestedModel.respondCalls.get());
    }

    @Test
    void observesNestedStreamEventsConcurrentlyAndSwallowsHandlerFailures() {
        var nestedModel = new ScriptedStreamingModel(
                () -> List.of(new StreamEvent.ResponseStarted(null),
                        delta("a"), completedText("nested success", "nested-response")));
        var nested = nestedAgent(nestedModel);
        var streamCalls = Collections.synchronizedList(new ArrayList<String>());
        var specificCalls = Collections.synchronizedList(new ArrayList<String>());
        var wildcardCalls = Collections.synchronizedList(new ArrayList<String>());
        var payloads = Collections.synchronizedList(new ArrayList<AgentToolStream.Event>());
        var specificStarted = new CountDownLatch(1);
        var onStreamReleased = new AtomicBoolean();
        var streamStarted = new CountDownLatch(1);

        var tool = nested.asTool(Agent.AsToolOptions.builder()
                .toolDescription("observe")
                .onStream(event -> {
                    payloads.add(event);
                    streamCalls.add(event.event().type().name());
                    if (event.event().type() == Runner.EventType.RAW_MODEL
                            && event.event().modelEvent() instanceof StreamEvent.ResponseStarted
                            && streamStarted.getCount() > 0) {
                        streamStarted.countDown();
                        // Proves handlers of one event run concurrently: this callback waits for
                        // the specific handler, which only runs in parallel with it.
                        onStreamReleased.set(specificStarted.await(5, TimeUnit.SECONDS));
                        throw new IllegalStateException("observer failure must be swallowed");
                    }
                })
                .build());
        tool.on(Runner.EventType.RAW_MODEL, event -> {
            specificCalls.add(event.event().type().name());
            if (event.event().modelEvent() instanceof StreamEvent.ResponseStarted) {
                specificStarted.countDown();
            }
        });
        tool.on("*", event -> wildcardCalls.add(event.event().type().name()));
        var parent = parentFor(tool);

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(parent, nested)).run("parent", "start"));

        assertEquals("nested success", completed.finalOutput().asText());
        assertTrue(onStreamReleased.get(), "onStream must not block the specific handler");
        assertFalse(payloads.isEmpty());
        var payload = payloads.get(0);
        assertEquals("nested", payload.agent().name());
        assertNotNull(payload.toolCall());
        assertEquals("nested-call", payload.toolCall().id());
        assertEquals(tool.spec().name(), payload.toolCall().name());

        long rawOnStream = streamCalls.stream().filter("RAW_MODEL"::equals).count();
        long rawSpecific = specificCalls.stream().filter("RAW_MODEL"::equals).count();
        long rawWildcard = wildcardCalls.stream().filter("RAW_MODEL"::equals).count();
        assertTrue(rawOnStream >= 2, "expected several raw model events, saw " + rawOnStream);
        assertEquals(rawOnStream, rawSpecific);
        assertEquals(rawOnStream, rawWildcard);
        assertTrue(specificCalls.stream().allMatch("RAW_MODEL"::equals),
                "specific handlers only observe their own event type");
        assertTrue(wildcardCalls.containsAll(streamCalls),
                "wildcard observes every event the onStream callback sees");
    }

    @Test
    void overflowsBlockedNestedProducerAtExplicitBudget() throws Exception {
        var handlerStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var extractorCalls = new AtomicInteger();
        var nestedModel = new ScriptedStreamingModel(
                () -> gatedStream(3, handlerStarted, null, "nested success"));
        var nested = nestedAgent(nestedModel);
        var tool = nested.asTool(Agent.AsToolOptions.builder()
                .toolDescription("nested events")
                .onStreamMaxPendingEvents(2)
                .onStream(blockingObserver(handlerStarted, release))
                .customOutputExtractor(output -> {
                    extractorCalls.incrementAndGet();
                    return Agent.json("unexpected success");
                })
                .build());
        var parent = parentFor(tool);
        try {
            var completed = assertInstanceOf(Runner.Completed.class,
                    new Runner(List.of(parent, nested)).run("parent", "start"));

            assertEquals("An error occurred while running the tool.",
                    completed.finalOutput().asText());
            assertFalse(completed.finalOutput().asText().contains("nested success"));
            assertEquals(0, extractorCalls.get());
            assertTrue(handlerStarted.await(20, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    @Test
    void usesDefaultBacklogBudgetWhenUnset() {
        var handlerStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var nestedModel = new ScriptedStreamingModel(
                () -> gatedStream(1030, handlerStarted, null, "nested success"));
        var nested = nestedAgent(nestedModel);
        var tool = nested.asTool(Agent.AsToolOptions.builder()
                .toolDescription("default budget")
                .onStream(blockingObserver(handlerStarted, release))
                .build());
        var parent = parentFor(tool);
        try {
            var completed = assertInstanceOf(Runner.Completed.class,
                    new Runner(List.of(parent, nested)).run("parent", "start"));
            assertEquals("An error occurred while running the tool.",
                    completed.finalOutput().asText());
        } finally {
            release.countDown();
        }
    }

    @Test
    void unlimitedBudgetDrainsEveryPendingEvent() throws Exception {
        var handlerStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var producerDone = new CountDownLatch(1);
        var rawEvents = Collections.synchronizedList(new ArrayList<StreamEvent>());
        var nestedModel = new ScriptedStreamingModel(
                () -> gatedStream(1030, handlerStarted, producerDone, "nested success"));
        var nested = nestedAgent(nestedModel);
        var block = blockingObserver(handlerStarted, release);
        var tool = nested.asTool(Agent.AsToolOptions.builder()
                .toolDescription("unlimited")
                .onStreamMaxPendingEvents(null)
                .onStream(event -> {
                    if (event.event().type() == Runner.EventType.RAW_MODEL) {
                        rawEvents.add(event.event().modelEvent());
                    }
                    block.accept(event);
                })
                .build());
        var parent = parentFor(tool);
        var future = CompletableFuture.supplyAsync(
                () -> new Runner(List.of(parent, nested)).run("parent", "start"));
        try {
            assertTrue(handlerStarted.await(20, TimeUnit.SECONDS));
            assertTrue(producerDone.await(5, TimeUnit.SECONDS),
                    "an unlimited budget must let the producer run to completion");
            assertFalse(future.isDone(), "the nested result waits for pending observers");
        } finally {
            release.countDown();
        }

        var completed = assertInstanceOf(Runner.Completed.class, future.get(10, TimeUnit.SECONDS));
        assertEquals("nested success", completed.finalOutput().asText());
        assertEquals(1030 + 2, rawEvents.size());
    }

    @Test
    void drainsPendingEventsBeforeReturning() throws Exception {
        var handlerStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var producerDone = new CountDownLatch(1);
        var rawTypes = Collections.synchronizedList(new ArrayList<String>());
        var nestedModel = new ScriptedStreamingModel(
                () -> gatedStream(3, handlerStarted, producerDone, "nested success"));
        var nested = nestedAgent(nestedModel);
        var block = blockingObserver(handlerStarted, release);
        var tool = nested.asTool(Agent.AsToolOptions.builder()
                .toolDescription("drain events")
                .onStreamMaxPendingEvents(5)
                .onStream(event -> {
                    if (event.event().type() != Runner.EventType.RAW_MODEL) return;
                    rawTypes.add(event.event().modelEvent().type());
                    block.accept(event);
                })
                .build());
        var parent = parentFor(tool);
        var future = CompletableFuture.supplyAsync(
                () -> new Runner(List.of(parent, nested)).run("parent", "start"));
        try {
            assertTrue(handlerStarted.await(20, TimeUnit.SECONDS));
            assertTrue(producerDone.await(5, TimeUnit.SECONDS));
            assertFalse(future.isDone(), "the run must not settle before its observers drain");
        } finally {
            release.countDown();
        }

        var completed = assertInstanceOf(Runner.Completed.class, future.get(10, TimeUnit.SECONDS));
        assertEquals("nested success", completed.finalOutput().asText());
        assertEquals(List.of("response_started", "output_text_delta", "output_text_delta",
                "output_text_delta", "response_done"), rawTypes);
    }

    @Test
    void stopsAwaitingBlockedHandlerWhenParentAborts() throws Exception {
        var cancellation = new Cancellation();
        var handlerStarted = new CountDownLatch(1);
        var handlerDone = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var interrupted = new AtomicBoolean();
        var nestedModel = new ScriptedStreamingModel(
                () -> List.of(new StreamEvent.ResponseStarted(null),
                        completedText("nested success", "nested-response")));
        var nested = nestedAgent(nestedModel);
        var tool = nested.asTool(Agent.AsToolOptions.builder()
                .toolDescription("cancel")
                .onStream(event -> {
                    if (event.event().type() != Runner.EventType.RAW_MODEL) return;
                    if (!(event.event().modelEvent() instanceof StreamEvent.ResponseStarted)) return;
                    if (handlerStarted.getCount() == 0) return;
                    handlerStarted.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException exit) {
                        interrupted.set(true);
                        Thread.currentThread().interrupt();
                        throw exit;
                    } finally {
                        handlerDone.countDown();
                    }
                })
                .build());
        var parent = parentFor(tool);
        var options = new Runner.Options(10, null, cancellation, null);
        var future = CompletableFuture.supplyAsync(
                () -> new Runner(List.of(parent, nested)).run(
                        "parent", List.of(Model.Item.user("start")), options));
        try {
            assertTrue(handlerStarted.await(20, TimeUnit.SECONDS));
            cancellation.cancel();
            var failure = assertThrows(ExecutionException.class,
                    () -> future.get(10, TimeUnit.SECONDS));
            assertInstanceOf(CancellationException.class, failure.getCause());
            assertTrue(handlerDone.await(5, TimeUnit.SECONDS));
            assertTrue(interrupted.get(), "a blocked observer is interrupted once the run aborts");
        } finally {
            release.countDown();
        }
    }

    @Test
    void reattachesObserversAfterResumeFromPause() {
        var workSpec = new Model.ToolSpec("work", "work", Agent.objectSchema());
        var nestedCalls = new AtomicInteger();
        var nested = Agent.builder("nested")
                .action(new Agent.Tool(workSpec,
                        (context, arguments) -> Agent.json("work done"),
                        (context, arguments) -> true, null, null, null))
                .model(request -> {
                    if (nestedCalls.incrementAndGet() == 1) {
                        return Model.Response.of(call("work-call", "work", Agent.json(Map.of())));
                    }
                    return Model.Response.text("nested success");
                })
                .build();
        var events = Collections.synchronizedList(new ArrayList<AgentToolStream.Event>());
        var tool = nested.asTool(Agent.AsToolOptions.builder()
                .toolDescription("observable")
                .onStream(events::add)
                .build());
        var parent = parentFor(tool);
        var agents = List.of(parent, nested);
        var durable = new Runner.DurableApprovals(
                "agent-tool-stream-resume", new CheckpointStore.Memory());
        var config = Runner.Config.builder().durable(durable).build();

        var paused = assertInstanceOf(Runner.Paused.class,
                new Runner(agents, config).run("parent", "start"));
        events.clear();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(agents, config).resume(paused.checkpoint(), true));

        assertEquals("nested success", completed.finalOutput().asText());
        var resumeCallIds = events.stream()
                .filter(event -> event.event().callId() != null)
                .map(event -> event.event().type() + ":" + event.event().callId())
                .toList();
        assertTrue(resumeCallIds.contains("TOOL_START:work-call"), resumeCallIds.toString());
        assertTrue(resumeCallIds.contains("TOOL_END:work-call"), resumeCallIds.toString());
        assertTrue(events.stream().anyMatch(event -> "nested".equals(event.agent().name())));
        assertTrue(events.stream()
                        .filter(event -> event.toolCall() != null)
                        .allMatch(event -> "nested-call".equals(event.toolCall().id())),
                "resumed events keep the invoking tool call");
    }
}
