package io.agenticbox.testing;

import io.agenticbox.Model;
import io.agenticbox.model.ModelRetryAdvice;
import io.agenticbox.model.ModelRetryAdviceRequest;
import io.agenticbox.model.StreamEvent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A deterministic model test double mirroring {@code ScriptedModel} in
 * {@code src/testing/scriptedModel.ts}: it consumes one scripted step per call and records the
 * calls. The {@link Step} factory methods ({@code response}, {@code modelResponse},
 * {@code modelError}, {@code modelResponder}, {@code modelStream}, {@code modelStreamResponder})
 * mirror the TypeScript step builders. Raw stream steps only support the streaming path
 * ({@link #stream}); a non-streaming {@link #respond} against a stream step raises
 * {@link InvalidScriptedModelStepException}.
 */
public final class ScriptedModel implements Model {
    /** A recorded model call. */
    public record Call(int index, boolean streamed, Request request) {}

    /** A scripted step. */
    @FunctionalInterface
    public interface Step {
        Response execute(Call call, Consumer<String> delta) throws Exception;
    }

    /** Derives a response from the recorded call (mirrors the TypeScript responder step). */
    @FunctionalInterface
    public interface Responder {
        Response apply(Call call) throws Exception;
    }

    /** Derives a raw stream from the recorded call (mirrors the TypeScript stream responder step). */
    @FunctionalInterface
    public interface StreamResponder {
        Iterable<StreamEvent> apply(Call call) throws Exception;
    }

    private final ArrayDeque<Step> steps = new ArrayDeque<>();
    private final ArrayList<Call> calls = new ArrayList<>();

    public ScriptedModel(Step... steps) {
        enqueue(steps);
    }

    public synchronized void enqueue(Step... additions) {
        steps.addAll(List.of(additions));
    }

    public synchronized List<Call> calls() {
        return List.copyOf(calls);
    }

    /** The first recorded call, or {@code null} when none has occurred. */
    public synchronized Call firstCall() {
        return calls.isEmpty() ? null : calls.get(0);
    }

    /** The most recent recorded call, or {@code null} when none has occurred. */
    public synchronized Call lastCall() {
        return calls.isEmpty() ? null : calls.get(calls.size() - 1);
    }

    public synchronized int remainingSteps() {
        return steps.size();
    }

    /** Throws when the script still contains unconsumed steps. */
    public synchronized void assertExhausted() {
        if (!steps.isEmpty()) {
            throw new IllegalStateException("Unconsumed model steps: " + steps.size());
        }
    }

    /** Creates a fixed response step (mirrors {@code modelResponse}). */
    public static Step response(Response response) {
        Objects.requireNonNull(response);
        return (call, delta) -> {
            if (call.streamed()) {
                for (var item : response.items()) {
                    call.request().cancellation().check();
                    if (item.kind() == Model.Kind.ASSISTANT && item.data().isTextual()) {
                        delta.accept(item.data().textValue());
                    }
                }
            }
            return response;
        };
    }

    /** Creates a fixed response step (alias of {@link #response}). */
    public static Step modelResponse(Response response) {
        return response(response);
    }

    /** Creates a fixed response step from assistant/tool-call items. */
    public static Step modelResponse(Model.Item... items) {
        return response(Model.Response.of(items));
    }

    /** Creates a failure step (mirrors {@code modelError}). */
    public static Step error(Exception failure) {
        Objects.requireNonNull(failure);
        return (call, delta) -> {
            throw failure;
        };
    }

    /** Creates a failure step (alias of {@link #error}). */
    public static Step modelError(Exception failure) {
        return error(failure);
    }

    /** Creates a responder step that derives its response from the recorded call. */
    public static Step modelResponder(Responder responder) {
        Objects.requireNonNull(responder);
        return (call, delta) -> Objects.requireNonNull(responder.apply(call), "responder returned no response");
    }

    /**
     * Creates a raw normalized stream step. Streaming calls push {@code output_text_delta}
     * text and return a synthesized text response; non-streaming calls are rejected.
     */
    public static Step modelStream(Iterable<StreamEvent> events) {
        Objects.requireNonNull(events);
        return (call, delta) -> {
            if (!call.streamed()) {
                throw incompatibleCall("stream", call.index());
            }
            return consumeStream(call, events, delta);
        };
    }

    /**
     * Creates a raw normalized stream derived from the recorded call. Streaming calls push
     * {@code output_text_delta} text and return a synthesized text response; non-streaming
     * calls are rejected.
     */
    public static Step modelStreamResponder(StreamResponder responder) {
        Objects.requireNonNull(responder);
        return (call, delta) -> {
            if (!call.streamed()) {
                throw incompatibleCall("stream_responder", call.index());
            }
            Iterable<StreamEvent> events = responder.apply(call);
            if (events == null) {
                throw new InvalidScriptedModelStepException(
                        InvalidScriptedModelStepException.Reason.INVALID_STREAM,
                        "ScriptedModel stream responder returned an invalid stream for call #"
                                + displayIndex(call.index()) + ".",
                        null, call.index(), "stream_responder");
            }
            return consumeStream(call, events, delta);
        };
    }

    @Override
    public Response respond(Request request) throws Exception {
        return execute(request, false, delta -> {});
    }

    @Override
    public Response stream(Request request, Consumer<String> delta) throws Exception {
        return execute(request, true, Objects.requireNonNull(delta));
    }

    private Response execute(Request request, boolean streamed, Consumer<String> delta) throws Exception {
        Objects.requireNonNull(request).cancellation().check();
        Call call;
        Step step;
        synchronized (this) {
            call = new Call(calls.size(), streamed, request);
            calls.add(call);
            step = steps.pollFirst();
        }
        if (step == null) {
            throw new IllegalStateException("Unexpected model call at index " + call.index());
        }
        Response response = Objects.requireNonNull(step.execute(call, delta), "Scripted step returned no response");
        request.cancellation().check();
        return response;
    }

    private static Response consumeStream(Call call, Iterable<StreamEvent> events, Consumer<String> delta)
            throws Exception {
        StringBuilder text = new StringBuilder();
        for (StreamEvent event : events) {
            call.request().cancellation().check();
            if (event instanceof StreamEvent.OutputTextDelta outputDelta) {
                text.append(outputDelta.delta());
                delta.accept(outputDelta.delta());
            }
        }
        call.request().cancellation().check();
        return text.length() == 0 ? Model.Response.text("") : Model.Response.text(text.toString());
    }

    private static InvalidScriptedModelStepException incompatibleCall(String stepType, int callIndex) {
        return new InvalidScriptedModelStepException(
                InvalidScriptedModelStepException.Reason.INCOMPATIBLE_CALL,
                "ScriptedModel cannot use raw " + stepType + " step for non-streaming call #"
                        + displayIndex(callIndex) + ".",
                null, callIndex, stepType);
    }

    private static int displayIndex(int index) {
        return index + 1;
    }
}
