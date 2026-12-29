package io.agenticbox.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.Cancellation;
import io.agenticbox.Model;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The request carries tracing/prompt state without losing the older shapes. */
class ModelRequestTracingTest {

    @Test
    void legacyConstructorsDefaultTracingToDisabled() {
        Model.Request seven = new Model.Request("agent", null, List.of(), List.of(), null, null,
            new Cancellation());

        assertEquals(ModelTracing.DISABLED, seven.tracing());
        assertNull(seven.prompt());

        Model.Request nine = new Model.Request("agent", null, List.of(), List.of(), null, null,
            new Cancellation(), "resp-1", "conv-1");

        assertEquals(ModelTracing.DISABLED, nine.tracing());
        assertEquals("resp-1", nine.previousResponseId());
    }

    @Test
    void tracingAndPromptAreCarriedThrough() {
        Prompt prompt = new Prompt("p-1", "2", java.util.Map.of("k", "v"));
        Model.Request request = new Model.Request("agent", "be nice", List.of(), List.of(), null, null,
            new Cancellation(), null, null, ModelTracing.ENABLED_WITHOUT_DATA, prompt);

        assertEquals(ModelTracing.ENABLED_WITHOUT_DATA, request.tracing());
        assertEquals(prompt, request.prompt());
        assertEquals("be nice", request.instructions());
    }

    @Test
    void aNullTracingFallsBackToDisabled() {
        Model.Request request = new Model.Request("agent", null, List.of(), List.of(), null, null,
            new Cancellation(), null, null, null, null);

        assertEquals(ModelTracing.DISABLED, request.tracing());
    }

    @Test
    void cancellationIsStillRequired() {
        assertThrows(NullPointerException.class, () -> new Model.Request("agent", null, List.of(), List.of(),
            null, null, null));
    }
}
