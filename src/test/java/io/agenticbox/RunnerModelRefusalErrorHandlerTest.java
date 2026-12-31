package io.agenticbox;

import static io.agenticbox.Agent.json;
import static io.agenticbox.Model.Response.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.error.ModelRefusalException;
import io.agenticbox.runner.RunErrorHandlerResult;
import io.agenticbox.runner.RunErrorHandlers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A refusal is a run failure with a handler of its own: the run ends on the handler's output, or on
 * the refusal when nobody answers for it.
 */
class RunnerModelRefusalErrorHandlerTest {
    private static JsonNode message(JsonNode... parts) {
        var content = JsonNodeFactory.instance.arrayNode();
        for (var part : parts) content.add(part);
        return json(Map.of("type", "message", "role", "assistant", "content", content));
    }

    private static JsonNode refusalPart(String text) {
        return json(Map.of("type", "refusal", "refusal", text));
    }

    private static JsonNode textPart(String text) {
        return json(Map.of("type", "output_text", "text", text));
    }

    /** A model that refuses instead of answering. */
    private static Agent refusing() {
        return Agent.builder("writer")
                .model(request -> of(Model.Item.assistant(message(refusalPart("I cannot help")))))
                .build();
    }

    private static Runner.Completed completed(Agent agent, RunErrorHandlers handlers) {
        var runner = new Runner(List.of(agent), Runner.Config.builder().errorHandlers(handlers).build());
        return assertInstanceOf(Runner.Completed.class, runner.run("writer", "write"));
    }

    @Test
    void aRefusalHandlerAnswersForARefusingModel() {
        var seen = new ArrayList<Exception>();
        var handlers = RunErrorHandlers.builder()
                .modelRefusal(input -> {
                    seen.add(input.error());
                    return RunErrorHandlerResult.of(json("Here is what I can offer instead"));
                })
                .build();

        var result = completed(refusing(), handlers);

        assertEquals("Here is what I can offer instead", result.finalOutput().asText());
        assertEquals(1, seen.size(), "the handler ran once");
        assertInstanceOf(ModelRefusalException.class, seen.get(0));
        assertEquals("I cannot help", ((ModelRefusalException) seen.get(0)).refusal());
    }

    @Test
    void aRunWithoutARefusalHandlerSurfacesTheRefusal() {
        var refusal = assertThrows(ModelRefusalException.class,
                () -> new Runner(List.of(refusing())).run("writer", "write"));

        assertEquals("I cannot help", refusal.refusal());
    }

    @Test
    void aHandlerThatDeclinesSurfacesTheRefusal() {
        var handlers = RunErrorHandlers.builder().modelRefusal(input -> null).build();

        assertThrows(ModelRefusalException.class, () -> completed(refusing(), handlers));
    }

    @Test
    void theFallbackAnswersWhenNoRefusalHandlerIsRegistered() {
        var handlers = RunErrorHandlers.builder()
                .maxTurns(input -> RunErrorHandlerResult.of(json("wrong kind")))
                .fallback(input -> RunErrorHandlerResult.of(json("fallback answer")))
                .build();

        assertEquals("fallback answer", completed(refusing(), handlers).finalOutput().asText());
    }

    @Test
    void anAnswerWithTextIsNotTreatedAsARefusal() {
        var answering = Agent.builder("writer")
                .model(request -> of(Model.Item.assistant(
                        message(textPart("Here is the answer"), refusalPart("but partly")))))
                .build();

        assertEquals("Here is the answer",
                assertInstanceOf(Runner.Completed.class,
                        new Runner(List.of(answering)).run("writer", "write"))
                        .finalOutput().asText());
    }

    @Test
    void aStructuredOutputSchemaGetsTheRefusalToo() {
        var schema = json(Map.of("type", "object", "required", List.of("title"),
                "properties", Map.of("title", Map.of("type", "string"))));
        var agent = Agent.builder("writer").outputSchema(schema).model(
                request -> of(Model.Item.assistant(message(refusalPart("no structured answer")))))
                .build();
        var handlers = RunErrorHandlers.builder()
                .modelRefusal(input -> RunErrorHandlerResult.of(json(Map.of("title", "Recovered"))))
                .build();

        var runner = new Runner(List.of(agent), Runner.Config.builder().errorHandlers(handlers).build());
        assertEquals("Recovered",
                assertInstanceOf(Runner.Completed.class, runner.run("writer", "write"))
                        .finalOutput().path("title").asText());
    }
}
