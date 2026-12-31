package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.ModelRefusalException;
import io.agenticbox.RunException.Kind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code test/run.structuredOutputPhases.test.ts}: a {@code commentary}-phased
 * assistant message stays in history but never becomes the structured answer, segmented
 * replies join their fragments around reasoning, commentary alone makes the turn run again
 * (so the turn budget fails it), and a refusal after commentary is preserved.
 */
class RunnerStructuredOutputPhasesTest {

    private static final com.fasterxml.jackson.databind.JsonNode REASONING = reasoning();
    private static final com.fasterxml.jackson.databind.JsonNode COMMENTARY = message("{\"answer\":\"checking\"}", "commentary");
    private static final com.fasterxml.jackson.databind.JsonNode FINAL = message("{\"answer\":\"done\"}", "final_answer");

    private static com.fasterxml.jackson.databind.node.ObjectNode objectNode() {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        return mapper.createObjectNode();
    }

    private static com.fasterxml.jackson.databind.JsonNode reasoning() {
        var node = objectNode().put("type", "reasoning");
        node.set("content", objectNode().arrayNode());
        return node;
    }

    private static com.fasterxml.jackson.databind.JsonNode message(String text, String phase) {
        var node = objectNode().put("type", "message").put("role", "assistant");
        if (phase != null) node.put("phase", phase);
        var content = objectNode().arrayNode();
        content.add(objectNode().put("type", "output_text").put("text", text));
        node.set("content", content);
        return node;
    }

    private static com.fasterxml.jackson.databind.JsonNode refusalMessage(String refusal) {
        var node = objectNode().put("type", "message").put("role", "assistant");
        var content = objectNode().arrayNode();
        content.add(objectNode().put("type", "refusal").put("refusal", refusal));
        node.set("content", content);
        return node;
    }

    private static Agent structuredAgent(com.fasterxml.jackson.databind.JsonNode... items) {
        var schema = Agent.json(Map.of(
                "type", "object",
                "required", List.of("answer"),
                "properties", Map.of("answer", Map.of("type", "string"))));
        return Agent.builder("Structured").outputSchema(schema)
                .model(req -> Model.Response.of(java.util.Arrays.stream(items)
                        .map(item -> Model.Item.assistant(item))
                        .toArray(Model.Item[]::new)))
                .build();
    }

    @Test
    void excludesCommentaryFromStructuredOutputButKeepsItInHistory() {
        var runner = new Runner(List.of(structuredAgent(REASONING, COMMENTARY, FINAL)));
        var result = completed(runner.run("Structured", "test"));

        assertEquals("done", result.finalOutput().get("answer").asText());
        // Commentary stays in the run's history; only its text is not the answer.
        long commentaryInHistory = result.history().stream()
                .filter(item -> item.kind() == Model.Kind.ASSISTANT)
                .filter(item -> "commentary".equals(item.data().path("phase").asText()))
                .count();
        assertEquals(1, commentaryInHistory);
    }

    @Test
    void joinsUnphasedAndFinalAnswerFragmentsAroundReasoning() {
        String fragment = "{\"answer\":";
        // No phase marker on the opening fragment: it is an unphased message.
        var unphased = message(fragment, null);
        var runner = new Runner(List.of(structuredAgent(unphased, REASONING, COMMENTARY,
                message("\"done\"}", "final_answer"))));
        var result = completed(runner.run("Structured", "test"));

        assertEquals("done", result.finalOutput().get("answer").asText());
    }

    @Test
    void usesLastNonCommentaryMessageForAnUnsegmentedStructuredResponse() {
        var earlier = message("Earlier text.", null);
        var runner = new Runner(List.of(structuredAgent(earlier, FINAL, COMMENTARY)));
        var result = completed(runner.run("Structured", "test"));

        assertEquals("done", result.finalOutput().get("answer").asText());
    }

    @Test
    void doesNotAcceptCommentaryAloneAsAStructuredAnswer() {
        var runner = new Runner(List.of(structuredAgent(REASONING, COMMENTARY)));
        var failure = assertThrows(RunException.class,
                () -> runner.run("Structured", List.of(Model.Item.user("test")),
                        new Runner.Options(1, null, null, null)));
        assertEquals(Kind.MAX_TURNS, failure.kind());
    }

    @Test
    void preservesAFinalRefusalAfterCommentary() {
        var runner = new Runner(List.of(structuredAgent(
                REASONING, COMMENTARY, refusalMessage("Cannot answer."))));
        var failure = assertThrows(ModelRefusalException.class,
                () -> runner.run("Structured", "test"));
        assertTrue(failure.getMessage().contains("Cannot answer."));
    }

    @Test
    void malformedStructuredTextIsAModelBehaviorFailure() {
        var schema = Agent.json(Map.of("type", "object"));
        var agent = Agent.builder("Broken").outputSchema(schema)
                .model(req -> Model.Response.of(Model.Item.assistant(
                        message("not json", "final_answer"))))
                .build();
        var failure = assertThrows(io.agenticbox.error.ModelBehaviorException.class,
                () -> new Runner(List.of(agent)).run("Broken", "test"));
        assertTrue(failure.getMessage().startsWith("Failed to parse final output"));
    }

    private static Runner.Completed completed(Runner.Result result) {
        return org.junit.jupiter.api.Assertions.assertInstanceOf(Runner.Completed.class, result);
    }
}
