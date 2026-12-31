package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxError;
import io.agenticbox.sandbox.events.SandboxEvent;
import io.agenticbox.sandbox.events.SandboxEventPhase;
import io.agenticbox.sandbox.events.SandboxEvents;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Trace;
import io.agenticbox.tracing.TracingContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Sandbox operation span parity. */
class SandboxSpansTest {

    private final List<SandboxEvent> events = new ArrayList<>();

    @AfterEach
    void cleanup() {
        SandboxEvents.clearSinks();
        TracingContext.resetCurrentSpan();
    }

    private Runnable sink() {
        return SandboxEvents.addSink(events::add);
    }

    @Test
    void withoutTracingTheCallbackStillRunsAndEventsAreEmitted() {
        sink();
        String result = SandboxSpans.withSandboxSpan("unix.bash", Map.of("cmd", "ls"),
                span -> {
                    assertNull(span);
                    return "done";
                });
        assertEquals("done", result);
        assertEquals(2, events.size());
        assertEquals(SandboxEventPhase.START, events.get(0).phase());
        assertEquals(SandboxEventPhase.END, events.get(1).phase());
        assertEquals("unix.bash", events.get(1).name());
        assertEquals("ls", events.get(1).data().get("cmd"));
        assertNotNull(events.get(1).durationMs());
    }

    @Test
    void failuresEmitAnErrorEventAndRethrow() {
        sink();
        IllegalStateException boom = new IllegalStateException("boom");
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> SandboxSpans.withSandboxSpan("unix.read", Map.of(), span -> {
                    throw boom;
                }));
        assertSame(boom, thrown);
        assertEquals(2, events.size());
        SandboxEvent error = events.get(1);
        assertEquals(SandboxEventPhase.ERROR, error.phase());
        assertEquals("boom", error.error().message());
        assertEquals("IllegalStateException", error.error().name());
    }

    @Test
    void sandboxErrorsCarryTheirCodeInTheEventPayload() {
        sink();
        SandboxError error = new SandboxError("mount failed");
        assertThrows(SandboxError.class,
                () -> SandboxSpans.withSandboxSpan("unix.mount", Map.of(), span -> {
                    throw error;
                }));
        SandboxEvent last = events.get(1);
        assertNotNull(last.error().code());
        assertNotNull(last.error().retryable());
    }

    @Test
    void anAmbientTraceProducesACustomSpanWithNameAndData() {
        sink();
        AtomicReference<Span<SpanData.CustomSpanData>> seen = new AtomicReference<>();
        TracingContext.withTrace("test", trace -> SandboxSpans.withSandboxSpan("unix.bash",
                Map.of("cmd", "pwd"), span -> {
                    seen.set(span);
                    return null;
                }));
        Span<SpanData.CustomSpanData> span = seen.get();
        assertNotNull(span);
        assertEquals("unix.bash", span.spanData().name());
        assertEquals("pwd", span.spanData().data().get("data").get("cmd").asText());
        assertNotNull(span.endedAt());
    }

    @Test
    void anExplicitParentTraceIsAdopted() {
        sink();
        Trace parent = Tr.newTrace();
        AtomicReference<Span<SpanData.CustomSpanData>> seen = new AtomicReference<>();
        SandboxSpans.withSandboxSpan("unix.write", Map.of(), span -> {
            seen.set(span);
            return null;
        }, parent);
        assertNotNull(seen.get());
        assertEquals(parent.traceId(), seen.get().traceId());
        assertEquals(2, events.size());
    }

    @Test
    void aSpanErrorIsRecordedOnTheSpanData() {
        sink();
        AtomicReference<Span<SpanData.CustomSpanData>> seen = new AtomicReference<>();
        TracingContext.withTrace("test", trace -> {
            try {
                SandboxSpans.withSandboxSpan("unix.bash", Map.of(), span -> {
                    seen.set(span);
                    throw new IllegalStateException("nope");
                });
            } catch (IllegalStateException expected) {
                // recorded below
            }
            return null;
        });
        assertTrue(seen.get().spanData().data().has("error"));
        assertTrue(seen.get().spanData().data().get("error").has("message"));
    }

    /** Helper to build a parent trace without depending on the tracing package internals. */
    static final class Tr {
        static Trace newTrace() {
            return new Trace(new io.agenticbox.tracing.TraceOptions(null, "sandbox", null, null, null, null),
                    io.agenticbox.tracing.Tracing.defaultProcessor());
        }
    }
}



