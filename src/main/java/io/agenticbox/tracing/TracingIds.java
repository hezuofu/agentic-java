package io.agenticbox.tracing;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * Trace/span ID generation and ISO timestamp helpers, mirroring
 * {@code packages/agentic/src/tracing/utils.ts}.
 */
public final class TracingIds {
    public static final String NOOP_TRACE_OR_SPAN_ID = "no-op";

    private static final DateTimeFormatter ISO_INSTANT = DateTimeFormatter.ISO_INSTANT;

    /** Full trace/span ID generator shape, mirroring {@code TracingIdGenerator}. */
    public interface TracingIdGenerator {
        String generateTraceId();
        String generateSpanId();
    }

    private TracingIds() {}

    /** ISO 8601 UTC timestamp equivalent to {@code new Date().toISOString()}. */
    public static String timeIso() {
        return ISO_INSTANT.format(Instant.now());
    }

    /** Trace ID equivalent to {@code trace_${uuid4().hex}}. */
    public static String generateTraceId() {
        return "trace_" + UUID.randomUUID().toString().replace("-", "");
    }

    /** Span ID equivalent to {@code span_${uuid4().hex.slice(0, 24)}}. */
    public static String generateSpanId() {
        return "span_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    }

    /** Group ID equivalent to {@code group_${uuid4().hex.slice(0, 24)}}. */
    public static String generateGroupId() {
        return "group_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    }

    /** Default generator mirroring {@code defaultTracingIdGenerator}. */
    public static final TracingIdGenerator DEFAULT = new TracingIdGenerator() {
        @Override public String generateTraceId() { return TracingIds.generateTraceId(); }
        @Override public String generateSpanId() { return TracingIds.generateSpanId(); }
    };
}
