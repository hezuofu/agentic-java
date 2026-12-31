package io.agenticbox.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.model.ModelRetryAdvice;
import io.agenticbox.model.ModelRetryAdviceRequest;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Ports the scripted-model error, exhaustion, and retry-advice behaviour. */
class ScriptedModelRetryAdviceTest {

    private static Model.Request request(String agent) {
        return new Model.Request(agent, "instructions", List.of(), List.of(), null, null,
                new io.agenticbox.Cancellation());
    }

    @Test
    void unexpectedCallsUseTheReferenceError() {
        ScriptedModel model = new ScriptedModel();
        UnexpectedModelCallException error = assertThrows(UnexpectedModelCallException.class,
                () -> model.respond(request("a")));
        assertEquals(0, error.callIndex());
        assertTrue(error.getMessage().contains("call #1"));
        assertEquals(1, model.calls().size());
    }

    @Test
    void unconsumedStepsUseTheReferenceError() {
        ScriptedModel model = new ScriptedModel(ScriptedModel.response(Model.Response.text("hi")));
        UnconsumedModelStepsException error =
                assertThrows(UnconsumedModelStepsException.class, model::assertComplete);
        assertEquals(1, error.remainingSteps());
        assertEquals("ScriptedModel has 1 unconsumed scripted step.", error.getMessage());
    }

    @Test
    void fixedAdviceIsConsumedOncePerMatch() throws Exception {
        Exception failure = new RuntimeException("boom");
        ModelRetryAdvice advice = ModelRetryAdvice.builder().suggested(true).reason("rate limit").build();
        ScriptedModel model = new ScriptedModel(ScriptedModel.modelError(failure, advice));

        Model.Request first = request("a");
        assertThrows(RuntimeException.class, () -> model.respond(first));
        ModelRetryAdviceRequest adviceRequest = new ModelRetryAdviceRequest(first, failure, false, 1);
        assertSame(advice, model.getRetryAdvice(adviceRequest));
        assertNull(model.getRetryAdvice(adviceRequest));
    }

    @Test
    void adviceIsKeyedByErrorIdentity() throws Exception {
        Exception failure = new RuntimeException("boom");
        ScriptedModel model = new ScriptedModel(
                ScriptedModel.modelError(failure, ModelRetryAdvice.builder().suggested(false).build()));
        Model.Request first = request("a");
        assertThrows(RuntimeException.class, () -> model.respond(first));

        Exception other = new RuntimeException("other");
        assertNull(model.getRetryAdvice(new ModelRetryAdviceRequest(first, other, false, 1)));
        assertNotNull(model.getRetryAdvice(new ModelRetryAdviceRequest(first, failure, false, 1)));
    }

    @Test
    void functionAdviceIsDerivedFromTheRequest() throws Exception {
        Exception failure = new RuntimeException("boom");
        Function<ModelRetryAdviceRequest, ModelRetryAdvice> derive =
                req -> ModelRetryAdvice.builder().reason("attempt " + req.attempt()).build();
        ScriptedModel model = new ScriptedModel(ScriptedModel.modelErrorWithAdvice(failure, derive));
        Model.Request first = request("a");
        assertThrows(RuntimeException.class, () -> model.respond(first));

        ModelRetryAdvice advice =
                model.getRetryAdvice(new ModelRetryAdviceRequest(first, failure, false, 3));
        assertEquals("attempt 3", advice.reason());
    }

    @Test
    void streamModeMustMatchToReuseAdvice() throws Exception {
        Exception failure = new RuntimeException("boom");
        ModelRetryAdvice advice = ModelRetryAdvice.builder().reason("stream").build();
        ScriptedModel model = new ScriptedModel(ScriptedModel.modelError(failure, advice));
        Model.Request first = request("a");
        assertThrows(RuntimeException.class, () -> model.stream(first, delta -> { }));

        // A non-streaming retry does not match a streaming failure.
        assertNull(model.getRetryAdvice(new ModelRetryAdviceRequest(first, failure, false, 1)));
        assertSame(advice, model.getRetryAdvice(new ModelRetryAdviceRequest(first, failure, true, 1)));
    }

    @Test
    void errorsWithoutAdviceThrowTheOriginalFailure() {
        RuntimeException failure = new IllegalStateException("nope");
        ScriptedModel model = new ScriptedModel(ScriptedModel.modelError(failure));
        Model.Request first = request("a");
        assertSame(failure, assertThrows(IllegalStateException.class, () -> model.respond(first)));
        assertNull(model.getRetryAdvice(new ModelRetryAdviceRequest(first, failure, false, 1)));
    }
}
