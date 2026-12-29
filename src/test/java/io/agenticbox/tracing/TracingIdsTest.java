package io.agenticbox.tracing;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class TracingIdsTest {
    @Test void traceIdHasTracePrefixAndNoDashes() {
        String id = TracingIds.generateTraceId();
        assertTrue(id.startsWith("trace_"));
        assertEquals(6 + 32, id.length());
        assertFalse(id.contains("-"));
    }

    @Test void spanIdHasSpanPrefixAnd24HexDigits() {
        String id = TracingIds.generateSpanId();
        assertTrue(id.startsWith("span_"));
        assertEquals(5 + 24, id.length());
        assertFalse(id.contains("-"));
    }

    @Test void groupIdHasGroupPrefix() {
        assertTrue(TracingIds.generateGroupId().startsWith("group_"));
    }

    @Test void timeIsoIsParseable() {
        java.time.Instant.parse(TracingIds.timeIso()); // must not throw
    }

    @Test void defaultGeneratorUsesStaticMethods() {
        assertTrue(TracingIds.DEFAULT.generateTraceId().startsWith("trace_"));
        assertTrue(TracingIds.DEFAULT.generateSpanId().startsWith("span_"));
    }

    @Test void noopIdConstant() {
        assertEquals("no-op", TracingIds.NOOP_TRACE_OR_SPAN_ID);
    }
}
