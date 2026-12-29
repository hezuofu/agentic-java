package io.agenticbox.tracing;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ConsoleSpanExporterTest {

    @BeforeEach
    @AfterEach
    void reset() {
        TracingConfig.setDisabled(false);
        SensitiveData.setSensitiveDataLoggingEnabled(true);
    }

    @Test void exportsTraceAndSpanLines() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        ConsoleSpanExporter exporter = new ConsoleSpanExporter(new PrintStream(buffer, true, StandardCharsets.UTF_8));

        Trace trace = new Trace(new TraceOptions(null, "wf", null, null, null, null), new RecordingProcessor());
        Span<SpanData.AgentSpanData> span = new Span<>(new SpanOptions<>(
                trace.traceId(), "span_x", null, new SpanData.AgentSpanData("agent", null, null, null),
                null, null, null, null, null), new RecordingProcessor());

        exporter.export(List.of(trace, span));
        String output = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("Export trace traceId=" + trace.traceId()));
        assertTrue(output.contains("Export span: {"));
        assertTrue(output.contains("\"id\":\"span_x\""));
    }

    @Test void redactsPayloadsWhenSensitiveDataLoggingDisabled() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        ConsoleSpanExporter exporter = new ConsoleSpanExporter(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        SensitiveData.setSensitiveDataLoggingEnabled(false);

        Span<SpanData.AgentSpanData> span = new Span<>(new SpanOptions<>(
                "t", "s", null, new SpanData.AgentSpanData("secret-agent", null, null, null),
                null, null, null, null, null), new RecordingProcessor());
        exporter.export(List.of(span));

        String output = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(output.contains("Span data is redacted."));
        assertFalse(output.contains("secret-agent"));
    }

    @Test void skipsExportWhenTracingDisabled() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        ConsoleSpanExporter exporter = new ConsoleSpanExporter(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        TracingConfig.setDisabled(true);
        exporter.export(List.of(new Trace(new TraceOptions(null, "wf", null, null, null, null), new RecordingProcessor())));
        assertEquals(0, buffer.size());
    }

    private static final class RecordingProcessor implements TracingProcessor {
        @Override public void onTraceStart(Trace trace) {
        }

        @Override public void onTraceEnd(Trace trace) {
        }

        @Override public void onSpanStart(Span<?> span) {
        }

        @Override public void onSpanEnd(Span<?> span) {
        }

        @Override public void shutdown(long timeoutMillis) {
        }

        @Override public void forceFlush() {
        }
    }
}
