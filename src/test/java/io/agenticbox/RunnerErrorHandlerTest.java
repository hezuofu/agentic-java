package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.runner.RunErrorData;
import io.agenticbox.runner.RunErrorHandlerResult;
import io.agenticbox.runner.RunErrorHandlers;
import io.agenticbox.runner.RunErrorKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A rejected final output is a recoverable failure: an error handler may supply the output for the
 * run, and the snapshot it receives carries the original input, the shaped history and the shaped
 * output.
 */
class RunnerErrorHandlerTest {
    private static final JsonNode SCHEMA = json(Map.of(
            "type", "object", "required", List.of("title"),
            "properties", Map.of("title", Map.of("type", "string"))));

    /** A model whose answer is plain text, so the declared object schema rejects it. */
    private static Agent unstructuredAnswer() {
        return Agent.builder("writer").outputSchema(SCHEMA)
                .model(req -> Model.Response.text("not structured")).build();
    }

    private static Runner runner(Agent agent, RunErrorHandlers handlers) {
        return new Runner(List.of(agent), Runner.Config.builder().errorHandlers(handlers).build());
    }

    @Test
    void aHandlerSuppliesTheOutputTheModelCouldNotProduce() {
        var errors = new ArrayList<Exception>();
        var handlers = RunErrorHandlers.builder()
                .on(RunErrorKind.INVALID_FINAL_OUTPUT, input -> {
                    errors.add(input.error());
                    return RunErrorHandlerResult.of(json(Map.of("title", "Recovered")));
                })
                .build();

        var result = assertInstanceOf(Runner.Completed.class,
                runner(unstructuredAnswer(), handlers).run("writer", "write"));

        assertEquals("Recovered", result.finalOutput().path("title").asText());
        assertEquals(1, errors.size(), "the handler ran once");
        assertInstanceOf(io.agenticbox.error.ModelBehaviorException.class, errors.get(0),
                "the handler sees a model-behavior failure");
        var last = result.newItems().get(result.newItems().size() - 1);
        assertEquals(Model.Kind.ASSISTANT, last.kind(),
                "the recovery is appended as an assistant message");
        assertTrue(last.data().asText().contains("Recovered"),
                "the recovery text is what reaches the transcript: " + last.data());
    }

    @Test
    void theRunSnapshotCarriesInputHistoryAndShapedOutput() {
        var seen = new ArrayList<RunErrorData>();
        var handlers = RunErrorHandlers.builder()
                .on(RunErrorKind.INVALID_FINAL_OUTPUT, input -> {
                    seen.add(input.runData());
                    return RunErrorHandlerResult.of(json(Map.of("title", "Recovered")));
                })
                .build();

        assertInstanceOf(Runner.Completed.class,
                runner(unstructuredAnswer(), handlers).run("writer", "write"));

        var data = seen.get(0);
        assertInstanceOf(List.class, data.input());
        assertEquals(1, ((List<?>) data.input()).size(), "the original input travels with the snapshot");
        assertEquals(((List<?>) data.input()).size() + 1, ((List<?>) data.history()).size(),
                "the turn input is the original input plus the continuation output: "
                        + data.history());
        assertEquals("writer", data.lastAgent().name());
        assertTrue(data.state() != null, "the run state is attached");
    }

    @Test
    void aHandlerThatDeclinesLeavesTheRunFailing() {
        var handlers = RunErrorHandlers.builder()
                .on(RunErrorKind.INVALID_FINAL_OUTPUT, input -> null)
                .build();

        assertThrows(io.agenticbox.error.ModelBehaviorException.class,
                () -> runner(unstructuredAnswer(), handlers).run("writer", "write"));
    }

    @Test
    void aRecoveryThatAlsoFailsValidationIsRejectedByName() {
        var handlers = RunErrorHandlers.builder()
                .on(RunErrorKind.INVALID_FINAL_OUTPUT,
                        input -> RunErrorHandlerResult.of(json(Map.of("wrong", "shape"))))
                .build();

        var failure = assertThrows(io.agenticbox.error.UserError.class,
                () -> runner(unstructuredAnswer(), handlers).run("writer", "write"));

        assertTrue(failure.getMessage().contains("Invalid run error handler finalOutput"),
                failure.getMessage());
    }

    @Test
    void aHandlerCanKeepItsOutputOutOfTheHistory() {
        var handlers = RunErrorHandlers.builder()
                .on(RunErrorKind.INVALID_FINAL_OUTPUT, input -> RunErrorHandlerResult.of(
                        json(Map.of("title", "Recovered")), false))
                .build();

        var result = assertInstanceOf(Runner.Completed.class,
                runner(unstructuredAnswer(), handlers).run("writer", "write"));

        assertEquals("Recovered", result.finalOutput().path("title").asText());
        for (var item : result.newItems()) {
            assertFalse(item.data().asText().contains("Recovered"),
                    "includeInHistory=false keeps the recovery out of the transcript: "
                            + result.newItems());
        }
    }

    @Test
    void aRunWithoutHandlersStillReportsTheBehaviorFailure() {
        var agent = unstructuredAnswer();

        assertThrows(io.agenticbox.error.ModelBehaviorException.class,
                () -> new Runner(List.of(agent)).run("writer", "write"));
    }
}
