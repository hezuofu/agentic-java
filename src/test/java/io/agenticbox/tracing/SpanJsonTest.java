package io.agenticbox.tracing;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.tracing.TracingProcessor;
import java.util.List;
import org.junit.jupiter.api.Test;

class SpanJsonTest {

    private final RecordingProcessor processor = new RecordingProcessor();

    @Test void spanSerializesWireShape() {
        Span<SpanData.AgentSpanData> span = new Span<>(new SpanOptions<>(
                "trace_abc", "span_123", "parent_9",
                new SpanData.AgentSpanData("assistant", List.of("other"), List.of("tool"), "text"),
                null, null, null, null, null), processor);
        JsonNode json = span.toJson();
        assertEquals("trace.span", json.get("object").asText());
        assertEquals("span_123", json.get("id").asText());
        assertEquals("trace_abc", json.get("trace_id").asText());
        assertEquals("parent_9", json.get("parent_id").asText());
        assertEquals("agent", json.get("span_data").get("type").asText());
        assertEquals("assistant", json.get("span_data").get("name").asText());
        assertTrue(json.get("span_data").has("handoffs"));
    }

    @Test void taskAndTurnFlattenToCustomSpanData() {
        Span<SpanData.TaskSpanData> task = new Span<>(new SpanOptions<>(
                "t", "s", null,
                new SpanData.TaskSpanData("workflow", new SpanData.TaskUsageData(1, 2, 3, 4, 5, 6)),
                null, null, null, null, null), processor);
        JsonNode taskJson = task.toJson();
        assertEquals("custom", taskJson.get("span_data").get("type").asText());
        assertEquals("task", taskJson.get("span_data").get("name").asText());
        assertEquals("task", taskJson.get("span_data").get("data").get("sdk_span_type").asText());
        assertEquals(6, taskJson.get("span_data").get("data").get("usage").get("total_tokens").asLong());
    }

    @Test void privateResponseFieldsRemovedOnExport() {
        Span<SpanData.ResponseSpanData> span = new Span<>(new SpanOptions<>(
                "t", "s", null,
                new SpanData.ResponseSpanData("resp_1",
                        AgentJson.text("secret"), AgentJson.obj()),
                null, null, null, null, null), processor);
        JsonNode spanData = span.toJson().get("span_data");
        assertFalse(spanData.has("_input"));
        assertFalse(spanData.has("_response"));
        assertEquals("response", spanData.get("type").asText());
    }

    @Test void includeTracingApiKeyIsOptIn() {
        Span<SpanData.CustomSpanData> span = new Span<>(new SpanOptions<>(
                "t", "s", null, new SpanData.CustomSpanData("x", AgentJson.obj()),
                null, null, null, null, "secret-key"), processor);
        assertFalse(span.toJson().has("tracing_api_key"));
        assertTrue(span.toJson(true).has("tracing_api_key"));
    }

    @Test void startAndEndPopulateTimestamps() {
        Span<SpanData.AgentSpanData> span = new Span<>(new SpanOptions<>(
                "t", "s", null, new SpanData.AgentSpanData("a", null, null, null),
                null, null, null, null, null), processor);
        assertNull(span.startedAt());
        span.start();
        assertNotNull(span.startedAt());
        span.end();
        assertNotNull(span.endedAt());
        assertEquals(1, processor.starts);
        assertEquals(1, processor.ends);
    }

    @Test void endTwiceIsIdempotent() {
        Span<SpanData.AgentSpanData> span = new Span<>(new SpanOptions<>(
                "t", "s", null, new SpanData.AgentSpanData("a", null, null, null),
                null, null, null, null, null), processor);
        span.start();
        span.end();
        span.end();
        assertEquals(1, processor.ends);
    }

    @Test void setErrorReflectedInJson() {
        Span<SpanData.AgentSpanData> span = new Span<>(new SpanOptions<>(
                "t", "s", null, new SpanData.AgentSpanData("a", null, null, null),
                null, null, null, null, null), processor);
        span.setError(new SpanError("boom"));
        JsonNode json = span.toJson();
        assertEquals("boom", json.get("error").get("message").asText());
    }

    private static final class RecordingProcessor implements TracingProcessor {
        int starts;
        int ends;

        @Override public void onTraceStart(Trace trace) {
        }

        @Override public void onTraceEnd(Trace trace) {
        }

        @Override public void onSpanStart(Span<?> span) {
            starts++;
        }

        @Override public void onSpanEnd(Span<?> span) {
            ends++;
        }

        @Override public void shutdown(long timeoutMillis) {
        }

        @Override public void forceFlush() {
        }
    }

    /** Local helpers to build JSON nodes without Jackson imports in each test. */
    static final class AgentJson {
        static ObjectNode obj() {
            return TracingJson.obj();
        }

        static JsonNode text(String value) {
            return TracingJson.tree(value);
        }
    }
}
