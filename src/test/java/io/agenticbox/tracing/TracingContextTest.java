package io.agenticbox.tracing;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TracingContextTest {

    @BeforeEach
    @AfterEach
    void resetTracing() {
        Tracing.setTracingDisabled(false);
        SensitiveData.setSensitiveDataLoggingEnabled(true);
        TracingContext.setTracingContextStorage(null);
    }

    @Test void withTraceRunsAndClosesTrace() {
        AtomicReference<Trace> seen = new AtomicReference<>();
        String result = TracingContext.withTrace("wf", trace -> {
            seen.set(trace);
            assertSame(trace, TracingContext.getCurrentTrace());
            return "done";
        });
        assertEquals("done", result);
        assertNotNull(seen.get());
        assertFalse(seen.get() instanceof NoopTrace, "tracing enabled so a real trace is created");
        // The lifecycle runs start() then end(); after the callback the trace is ended.
        assertFalse(seen.get().started());
        assertNull(TracingContext.getCurrentTrace(), "context restored after withTrace");
    }

    @Test void spanCreatedInsideTracePicksUpParent() {
        TracingContext.withTrace("wf", trace -> {
            Span<?> span = Tracing.getGlobalTraceProvider().createSpan(
                    CreateSpanOptions.of(new SpanData.AgentSpanData("agent", null, null, null)));
            assertEquals(trace.traceId(), span.traceId());
            assertNull(span.parentId(), "span without a current span should hang off the trace");
            return 0;
        });
    }

    @Test void nestedSpansSetParentChain() {
        TracingContext.withTrace("wf", trace -> {
            Span<?> parent = Tracing.getGlobalTraceProvider().createSpan(
                    CreateSpanOptions.of(new SpanData.AgentSpanData("parent", null, null, null)));
            TracingContext.setCurrentSpan(parent);
            Span<?> child = Tracing.getGlobalTraceProvider().createSpan(
                    CreateSpanOptions.of(new SpanData.AgentSpanData("child", null, null, null)));
            assertEquals(parent.spanId(), child.parentId());
            TracingContext.resetCurrentSpan();
            return 0;
        });
    }

    @Test void spanWithoutTraceIsNoop() {
        Span<?> span = Tracing.getGlobalTraceProvider().createSpan(
                CreateSpanOptions.of(new SpanData.AgentSpanData("agent", null, null, null)));
        assertTrue(span instanceof NoopSpan);
    }

    @Test void withTraceContextRestoresCapturedSnapshot() {
        TracingContext.withTrace("wf", trace -> {
            TracingContext.TraceContextSnapshot snapshot = TracingContext.getCurrentTraceContext();
            assertNotNull(snapshot);
            TracingContext.withTraceContext(null, () -> {
                assertNull(TracingContext.getCurrentTrace());
                return 0;
            });
            assertSame(trace, TracingContext.getCurrentTrace(), "snapshot restored outer context");
            return 0;
        });
    }

    @Test void disabledTracingProducesNoopTraceAndSpan() {
        Tracing.setTracingDisabled(true);
        Trace trace = Tracing.getGlobalTraceProvider().createTrace(TraceOptions.of("wf"));
        assertTrue(trace instanceof NoopTrace);
        Span<?> span = Tracing.getGlobalTraceProvider().createSpan(
                CreateSpanOptions.of(new SpanData.AgentSpanData("a", null, null, null)));
        assertTrue(span instanceof NoopSpan);
    }

    @Test void customIdGeneratorIsHonored() {
        TraceProvider provider = Tracing.getGlobalTraceProvider();
        provider.setIdGenerator(new TraceProviderOptions(() -> "trace_custom", () -> "span_custom"));
        try {
            assertEquals("trace_custom", provider.generateTraceId());
            assertEquals("span_custom", provider.generateSpanId());
        } finally {
            provider.setIdGenerator(TraceProviderOptions.DEFAULT);
        }
    }
}
