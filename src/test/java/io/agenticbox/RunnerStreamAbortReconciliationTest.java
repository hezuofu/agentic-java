package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.model.CompletedResponse;
import io.agenticbox.model.StreamEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

/**
 * A streamed turn that is cancelled after the model announced a tool call closes that call with a
 * synthetic result, so the server-side conversation is left usable.
 */
class RunnerStreamAbortReconciliationTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** A streaming model that announces one function call, then honours cancellation. */
    private static final class CancellingStreamModel implements Model.Streaming {
        private final Cancellation cancellation;
        private final List<Model.Request> repairs = new ArrayList<>();
        private int streams;

        CancellingStreamModel(Cancellation cancellation) {
            this.cancellation = cancellation;
        }

        @Override
        public Model.Response respond(Model.Request request) {
            repairs.add(request);
            return new Model.Response(List.of(Model.Item.assistant(Agent.json("repaired"))),
                    new Model.Usage(1, 3, 4), "resp_repaired", "req_2", null, null);
        }

        @Override
        public Iterable<StreamEvent> getStreamedResponse(Model.Request request) {
            streams += 1;
            return () -> new java.util.Iterator<>() {
                private int step;

                @Override
                public boolean hasNext() {
                    return step < 3;
                }

                @Override
                public StreamEvent next() {
                    step += 1;
                    if (step == 1) {
                        ObjectNode created = JSON.createObjectNode();
                        created.put("type", "response.created");
                        created.set("response", JSON.createObjectNode().put("id", "resp_stream"));
                        return new StreamEvent.GenericItem(created, null, null);
                    }
                    if (step == 2) {
                        ObjectNode item = JSON.createObjectNode();
                        item.put("type", "function_call");
                        item.put("call_id", "call_1");
                        item.put("name", "work");
                        item.set("caller", JSON.createObjectNode().put("type", "direct"));
                        ObjectNode done = JSON.createObjectNode();
                        done.put("type", "response.output_item.done");
                        done.set("item", item);
                        // The user cancels while the announcement is still being processed.
                        cancellation.cancel();
                        return new StreamEvent.GenericItem(done, null, null);
                    }
                    ObjectNode usage = JSON.createObjectNode();
                    return new StreamEvent.ResponseCompleted(
                            new CompletedResponse("resp_stream", "req", usage, null, JSON.createArrayNode()), null);
                }
            };
        }
    }

    private static Agent agent(Model model) {
        return Agent.builder("writer").model(model).build();
    }

    @Test
    void aCancelledStreamClosesPendingCallsForTheServerConversation() {
        var cancellation = new Cancellation();
        var model = new CancellingStreamModel(cancellation);
        var runner = new Runner(List.of(agent(model)), null, null, new Runner.Retry(1, error -> false),
                null, null);

        var options = new Runner.Options(3, new Session.Memory(), cancellation,
                event -> { }, null, "resp_previous", "conv_1");

        assertThrows(CancellationException.class, () -> runner.run("writer", List.of(Model.Item.user("go")),
                options));

        assertEquals(1, model.repairs.size());
        var repair = model.repairs.get(0);
        assertEquals("conv_1", repair.conversationId());
        // A server-owned conversation keeps the request's own previous response id.
        assertEquals("resp_previous", repair.previousResponseId());
        assertEquals(1, repair.history().size(), repair.history().toString());
        var closed = repair.history().get(0);
        assertEquals(Model.Kind.TOOL_RESULT, closed.kind());
        assertEquals("call_1", closed.id());
        assertEquals("work", closed.name());
        assertEquals("function_call_result", closed.data().path("type").asText());
        assertEquals("incomplete", closed.data().path("status").asText());
        assertEquals("aborted", closed.data().path("output").path("text").asText());
    }

    @Test
    void aLocalHistoryRunSkipsTheRepairCall() {
        var cancellation = new Cancellation();
        var model = new CancellingStreamModel(cancellation);
        var runner = new Runner(List.of(agent(model)), null, null, new Runner.Retry(1, error -> false),
                null, null);

        assertThrows(CancellationException.class, () -> runner.run("writer", List.of(Model.Item.user("go")),
                new Runner.Options(3, new Session.Memory(), cancellation, event -> { })));

        assertTrue(model.repairs.isEmpty());
    }

    @Test
    void aFinishedStreamHasNothingToReconcile() {
        var cancellation = new Cancellation();
        Model streaming = new Model.Streaming() {
            @Override
            public Model.Response respond(Model.Request request) {
                return Model.Response.text("done");
            }

            @Override
            public Iterable<StreamEvent> getStreamedResponse(Model.Request request) {
                ObjectNode usage = JSON.createObjectNode();
                usage.put("requests", 1);
                usage.put("inputTokens", 1);
                usage.put("outputTokens", 1);
                ObjectNode item = JSON.createObjectNode();
                item.put("kind", "ASSISTANT");
                item.putNull("id");
                item.putNull("name");
                item.set("data", Agent.json("done"));
                var output = JSON.createArrayNode().add(item);
                return List.of(new StreamEvent.ResponseCompleted(
                        new CompletedResponse("resp_done", "req", usage, null, output), null));
            }
        };
        var runner = new Runner(List.of(agent(streaming)), null, null, new Runner.Retry(1, error -> false),
                null, null);

        var result = runner.run("writer", List.of(Model.Item.user("go")),
                new Runner.Options(3, new Session.Memory(), cancellation, event -> { }, null, null, "conv_1"));

        assertNotNull(result);
        assertTrue(result instanceof Runner.Completed, result.toString());
    }
}
