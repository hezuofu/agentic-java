package io.agenticbox.tracing;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class BatchTraceProcessorTest {

    @Test void buffersSpansAndFlushesThem() {
        RecordingExporter exporter = new RecordingExporter();
        BatchTraceProcessor processor = new BatchTraceProcessor(exporter,
                new BatchTraceProcessor.Options(100, 10, 10_000, 0.9));
        Span<SpanData.AgentSpanData> span = new Span<>(new SpanOptions<>(
                "t", "s", null, new SpanData.AgentSpanData("a", null, null, null),
                null, null, null, null, null), processor);
        processor.onSpanEnd(span);
        assertEquals(1, processor.bufferedCount());
        processor.forceFlush();
        assertEquals(0, processor.bufferedCount());
        assertEquals(1, exporter.totalExported());
        processor.shutdown(0);
    }

    @Test void dropsWhenBufferFull() {
        RecordingExporter exporter = new RecordingExporter();
        BatchTraceProcessor processor = new BatchTraceProcessor(exporter,
                new BatchTraceProcessor.Options(2, 10, 10_000, 0.9));
        for (int i = 0; i < 3; i++) {
            processor.onSpanEnd(new Span<>(new SpanOptions<>(
                    "t", "s" + i, null, new SpanData.AgentSpanData("a", null, null, null),
                    null, null, null, null, null), processor));
        }
        assertTrue(processor.bufferedCount() <= 2, "buffer must not exceed maxQueueSize");
        processor.shutdown(0);
    }

    @Test void exporterFailuresDoNotBreakTheProcessor() {
        ThrowingExporter exporter = new ThrowingExporter();
        BatchTraceProcessor processor = new BatchTraceProcessor(exporter,
                new BatchTraceProcessor.Options(10, 5, 10_000, 0.2));
        for (int i = 0; i < 5; i++) {
            processor.onSpanEnd(new Span<>(new SpanOptions<>(
                    "t", "s" + i, null, new SpanData.AgentSpanData("a", null, null, null),
                    null, null, null, null, null), processor));
        }
        processor.forceFlush(); // must not throw
        assertEquals(5, exporter.attempts, "all five items must be attempted across batches");
        processor.shutdown(0);
    }

    private static final class RecordingExporter implements TracingExporter {
        final List<Object> exported = new ArrayList<>();

        @Override public void export(List<?> items) {
            exported.addAll(items);
        }

        int totalExported() {
            return exported.size();
        }
    }

    private static final class ThrowingExporter implements TracingExporter {
        int attempts;

        @Override public void export(List<?> items) {
            attempts += items.size();
            throw new IllegalStateException("boom");
        }
    }
}
