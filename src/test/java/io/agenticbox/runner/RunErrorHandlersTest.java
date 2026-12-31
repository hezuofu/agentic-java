package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.error.MaxTurnsExceededException;
import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.error.ModelRefusalException;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Ports handler resolution from {@code src/runner/errorHandlers.ts}. */
class RunErrorHandlersTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static RunErrorHandler always(String text) {
        return input -> RunErrorHandlerResult.of(JSON.valueToTree(text));
    }

    private static RunErrorHandlerInput input(Exception error) {
        return new RunErrorHandlerInput(error, null, RunErrorData.ofInput("hi"));
    }

    @Test
    void kindInferenceUsesTheExceptionClass() {
        assertEquals(RunErrorKind.MAX_TURNS,
                RunErrorHandlers.inferKind(new MaxTurnsExceededException("turns")));
        assertEquals(RunErrorKind.MODEL_REFUSAL,
                RunErrorHandlers.inferKind(new ModelRefusalException("no")));
        assertEquals(RunErrorKind.INVALID_FINAL_OUTPUT,
                RunErrorHandlers.inferKind(new ModelBehaviorException("bad")));
        assertNull(RunErrorHandlers.inferKind(new IllegalStateException("other")));
    }

    @Test
    void kindSpecificHandlerWinsOverTheFallback() throws Exception {
        var handlers = RunErrorHandlers.builder()
                .maxTurns(always("specific"))
                .fallback(always("fallback"))
                .build();
        var resolution = handlers.resolve(new MaxTurnsExceededException("turns")).orElseThrow();
        assertEquals(RunErrorKind.MAX_TURNS, resolution.kind());
        assertEquals("specific",
                resolution.invoke(input(new MaxTurnsExceededException("turns")))
                        .orElseThrow().finalOutput().asText());
    }

    @Test
    void fallbackHandlesKindsWithoutADedicatedHandler() throws Exception {
        var handlers = RunErrorHandlers.builder().fallback(always("fallback")).build();
        var resolution = handlers.resolve(new ModelRefusalException("no")).orElseThrow();
        assertEquals("fallback",
                resolution.invoke(input(new ModelRefusalException("no")))
                        .orElseThrow().finalOutput().asText());
    }

    @Test
    void unresolvedErrorsYieldNothing() {
        assertTrue(RunErrorHandlers.builder().build().resolve(
                new MaxTurnsExceededException("turns")).isEmpty());
        assertTrue(RunErrorHandlers.builder().maxTurns(always("x")).build().resolve(
                new IllegalStateException("unrelated")).isEmpty());
    }

    @Test
    void anExplicitKindMustStillMatchTheExceptionClass() {
        var handlers = RunErrorHandlers.builder().modelRefusal(always("x")).build();
        assertTrue(handlers.resolve(new MaxTurnsExceededException("turns"),
                RunErrorKind.MODEL_REFUSAL).isEmpty());
        assertTrue(handlers.resolve(new MaxTurnsExceededException("turns"),
                RunErrorKind.MAX_TURNS).isEmpty());
    }

    @Test
    void anErrorIsOnlyOfferedOnce() {
        var handlers = RunErrorHandlers.builder().maxTurns(always("x")).build();
        var error = new MaxTurnsExceededException("turns");
        assertEquals(1, handlers.resolve(error).stream().count());
        assertTrue(handlers.resolve(error).isEmpty());
    }

    @Test
    void declinedHandlerReturnsEmpty() throws Exception {
        RunErrorHandler declining = handlerInput -> null;
        var handlers = RunErrorHandlers.builder().maxTurns(declining).build();
        var resolution = handlers.resolve(new MaxTurnsExceededException("turns")).orElseThrow();
        assertTrue(resolution.invoke(input(new MaxTurnsExceededException("turns"))).isEmpty());
    }

    @Test
    void includeInHistoryDefaultsToTrueOnlyWhenAbsent() {
        assertTrue(RunErrorHandlerResult.of(JSON.valueToTree("x")).includesInHistory());
        assertTrue(RunErrorHandlerResult.of(JSON.valueToTree("x"), null).includesInHistory());
        assertFalse(RunErrorHandlerResult.of(JSON.valueToTree("x"), false).includesInHistory());
        assertTrue(RunErrorHandlerResult.of(JSON.valueToTree("x"), true).includesInHistory());
    }

    @Test
    void resultAndInputAreDefensive() {
        var node = JSON.createObjectNode().put("k", "v");
        RunErrorHandlerResult result = RunErrorHandlerResult.of(node);
        ((com.fasterxml.jackson.databind.node.ObjectNode) node).put("k", "changed");
        assertEquals("v", result.finalOutput().get("k").asText());
        assertThrows(NullPointerException.class, () -> RunErrorHandlerResult.of(null));
        assertThrows(NullPointerException.class,
                () -> new RunErrorHandlerInput(null, null, RunErrorData.ofInput("x")));
    }

    @Test
    void emptySetIsReported() {
        assertTrue(RunErrorHandlers.builder().build().isEmpty());
        assertFalse(RunErrorHandlers.builder().fallback(input -> null).build().isEmpty());
    }

    @Test
    void wireValuesRoundTrip() {
        assertEquals("maxTurns", RunErrorKind.MAX_TURNS.wireValue());
        assertEquals("invalidFinalOutput", RunErrorKind.INVALID_FINAL_OUTPUT.wireValue());
        assertEquals(Optional.of(RunErrorKind.MODEL_REFUSAL),
                Optional.ofNullable(RunErrorKind.fromWire("modelRefusal")));
        assertNull(RunErrorKind.fromWire("nope"));
    }
}
