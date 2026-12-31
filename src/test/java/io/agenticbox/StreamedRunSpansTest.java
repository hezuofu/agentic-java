package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Tracing;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pins the tracing behaviour of a streamed run: {@link StreamedRunResult} only moves {@code run}
 * onto a worker thread and relays its events, so the run still owns the task span and closes it
 * before the last event reaches the consumer. The reference defers the trace end until the stream
 * loop drains; the span tree is the same, which is what this pins.
 */
class StreamedRunSpansTest {

    private final RunnerSpansTest.Recorder recorder = new RunnerSpansTest.Recorder();

    @BeforeEach
    void installRecorder() {
        Tracing.setTracingDisabled(false);
        Tracing.setTraceProcessors(List.of(recorder));
    }

    @AfterEach
    void restoreProcessors() {
        Tracing.setTraceProcessors(List.of(Tracing.defaultProcessor()));
    }

    private static boolean isNamedTaskSpan(Span<?> span) {
        return span.spanData() instanceof SpanData.TaskSpanData task
                && "Agent workflow".equals(task.name());
    }

    @Test
    void aStreamedRunEmitsTheSameTaskSpanAsASynchronousRun() throws Exception {
        var agent = Agent.builder("bob").model(request -> Model.Response.text("hi")).build();
        var runner = new Runner(List.of(agent));

        var streamed = StreamedRunResult.start(runner, "bob", "hello");
        var result = streamed.await();

        assertTrue(result instanceof Runner.Completed, "the streamed run completes");
        boolean taskStarted = recorder.started.stream().anyMatch(StreamedRunSpansTest::isNamedTaskSpan);
        assertTrue(taskStarted, "the streamed run opens the task span");
        assertEquals(1, recorder.traces.size(), "exactly one trace wraps the run");
        assertTrue(recorder.ended.stream().anyMatch(StreamedRunSpansTest::isNamedTaskSpan),
                "the task span closes before the consumer sees the end of the stream");
    }
}
