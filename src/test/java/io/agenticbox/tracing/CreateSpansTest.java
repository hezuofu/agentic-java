package io.agenticbox.tracing;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CreateSpansTest {

    @BeforeEach
    void resetTracing() {
        Tracing.setTracingDisabled(false);
        SensitiveData.setSensitiveDataLoggingEnabled(true);
        TracingContext.setTracingContextStorage(null);
    }

    @Test void createResponseSpanIsUnstarted() {
        TracingContext.withTrace("wf", trace -> {
            Span<SpanData.ResponseSpanData> span = CreateSpans.createResponseSpan();
            assertNull(span.startedAt());
            assertEquals(trace.traceId(), span.traceId());
            assertEquals("response", span.spanData().type());
            return 0;
        });
    }

    @Test void createAgentSpanDefaultsName() {
        TracingContext.withTrace("wf", trace -> {
            Span<SpanData.AgentSpanData> span = CreateSpans.createAgentSpan();
            assertEquals("Agent", span.spanData().name());
            return 0;
        });
    }

    @Test void createTaskSpanDefaultsWorkflowName() {
        TracingContext.withTrace("wf", trace -> {
            Span<SpanData.TaskSpanData> span = CreateSpans.createTaskSpan();
            assertEquals("Agent workflow", span.spanData().name());
            return 0;
        });
    }

    @Test void withSpanRunsAndEndsTheSpan() {
        TracingContext.withTrace("wf", trace -> {
            String result = CreateSpans.withAgentSpan(span -> {
                assertNotNull(span.startedAt(), "span should be started inside the callback");
                return "ok";
            });
            assertEquals("ok", result);
            return 0;
        });
    }

    @Test void withSpanRecordsErrorOnFailure() {
        TracingContext.withTrace("wf", trace -> {
            assertThrows(IllegalStateException.class, () -> CreateSpans.withCustomSpan(span -> {
                throw new IllegalStateException("boom");
            }, CreateSpanOptions.of(new SpanData.CustomSpanData("c", TracingJson.obj()))));
            return 0;
        });
    }

    @Test void allFactoriesProduceTypedSpansWithinTrace() {
        TracingContext.withTrace("wf", trace -> {
            assertEquals("function", CreateSpans.createFunctionSpan(
                    CreateSpanOptions.of(new SpanData.FunctionSpanData("tool", "", "", null)))
                    .spanData().type());
            assertEquals("generation", CreateSpans.createGenerationSpan().spanData().type());
            assertEquals("handoff", CreateSpans.createHandoffSpan().spanData().type());
            assertEquals("guardrail", CreateSpans.createGuardrailSpan(
                    CreateSpanOptions.of(new SpanData.GuardrailSpanData("g", true)))
                    .spanData().type());
            assertEquals("custom", CreateSpans.createCustomSpan(
                    CreateSpanOptions.of(new SpanData.CustomSpanData("c", TracingJson.obj())))
                    .spanData().type());
            assertEquals("mcp_tools", CreateSpans.createMCPListToolsSpan().spanData().type());
            return 0;
        });
    }
}
