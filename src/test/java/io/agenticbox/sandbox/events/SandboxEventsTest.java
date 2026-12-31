package io.agenticbox.sandbox.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxExecTimeoutError;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SandboxEventsTest {

    @AfterEach
    void tearDown() {
        SandboxEvents.clearSinks();
    }

    @Test
    void emitWithNoSinksIsNoOp() {
        SandboxEvents.emit(SandboxEvent.start("exec", null));
        assertEquals(0, SandboxEvents.sinkCount());
    }

    @Test
    void addSinkDeliversEventsAndRemovalStopsThem() {
        List<SandboxEvent> seen = new ArrayList<>();
        Runnable remove = SandboxEvents.addSink(seen::add);

        SandboxEvents.emit(SandboxEvent.start("exec", Map.of("cmd", "ls")));
        assertEquals(1, seen.size());
        assertEquals("exec", seen.get(0).name());
        assertEquals(SandboxEventPhase.START, seen.get(0).phase());

        remove.run();
        SandboxEvents.emit(SandboxEvent.end("exec", null, 12L));
        assertEquals(1, seen.size());
        assertEquals(0, SandboxEvents.sinkCount());
    }

    @Test
    void failingSinkDoesNotBlockSiblings() {
        List<SandboxEvent> healthy = new ArrayList<>();
        SandboxEvents.addSink(event -> {
            throw new IllegalStateException("boom");
        });
        SandboxEvents.addSink(healthy::add);

        SandboxEvents.emit(SandboxEvent.start("snapshot", null));

        assertEquals(1, healthy.size(), "healthy sink must still receive the event");
    }

    @Test
    void jsonlSinkWritesOneLinePerEvent() throws Exception {
        List<String> lines = new ArrayList<>();
        SandboxEventSink sink = SandboxEventSinks.jsonl((java.util.function.Consumer<String>) lines::add);

        sink.accept(SandboxEvent.start("exec", Map.of("cmd", "ls")));
        sink.accept(SandboxEvent.end("exec", null, 5L));

        assertEquals(2, lines.size());
        lines.forEach(line -> assertTrue(line.endsWith("\n"), "each JSONL record ends with a newline"));
        String json = lines.get(0);
        assertTrue(json.contains("\"type\":\"sandbox_operation\""));
        assertTrue(json.contains("\"name\":\"exec\""));
        assertTrue(json.contains("\"phase\":\"start\""));
        assertTrue(json.contains("\"cmd\":\"ls\""));
        assertFalse(json.contains("durationMs"), "absent optional fields are omitted");
    }

    @Test
    void endEventCarriesDurationAndOmitsError() {
        SandboxEvent event = SandboxEvent.end("exec", null, 42L);
        Map<String, Object> json = event.toJson();

        assertEquals(SandboxEvent.TYPE, json.get("type"));
        assertEquals("end", json.get("phase"));
        assertEquals(42L, json.get("durationMs"));
        assertNull(json.get("error"));
        assertNull(json.get("data"));
        assertNotNull(json.get("timestamp"));
    }

    @Test
    void errorEventCarriesSerializedSandboxError() {
        SandboxEventError serialized = SandboxEventSinks.serializeError(
            new SandboxExecTimeoutError("exec timed out", Map.of("timeoutMs", 1000))
        );

        assertEquals("SandboxExecTimeoutError", serialized.name());
        assertEquals("exec timed out", serialized.message());
        assertEquals(SandboxErrorCode.EXEC_TIMEOUT.wireValue(), serialized.code());
        assertEquals(Boolean.FALSE, serialized.retryable());

        Map<String, Object> json = SandboxEvent.error("exec", null, 1000L, serialized).toJson();
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) json.get("error");
        assertEquals("exec_timeout", error.get("code"));
        assertEquals(Boolean.FALSE, error.get("retryable"));
    }

    @Test
    void serializeErrorFallsBackForNonSandboxThrowables() {
        SandboxEventError serialized = SandboxEventSinks.serializeError(new IllegalArgumentException("bad arg"));

        assertEquals("IllegalArgumentException", serialized.name());
        assertEquals("bad arg", serialized.message());
        assertNull(serialized.code());
        assertNull(serialized.retryable());
    }

    @Test
    void chainedSinkDeliversToAllChildrenAndIsolatesFailures() throws Exception {
        List<String> a = new ArrayList<>();
        List<String> b = new ArrayList<>();
        SandboxEventSink chained = SandboxEventSinks.chained(
            event -> a.add(event.name()),
            event -> {
                throw new RuntimeException("child failed");
            },
            event -> b.add(event.name())
        );

        chained.accept(SandboxEvent.start("mount", null));

        assertEquals(List.of("mount"), a);
        assertEquals(List.of("mount"), b, "a failing child must not stop later children");
    }

    @Test
    void chainedSinkRequiresAtLeastOneChild() {
        assertThrows(IllegalArgumentException.class, SandboxEventSinks::chained);
    }

    @Test
    void eventRejectsBlankNameAndNullPhase() {
        assertThrows(IllegalArgumentException.class, () -> SandboxEvent.start(" ", null));
        assertThrows(
            IllegalArgumentException.class,
            () -> new SandboxEvent("exec", null, "2026-01-01T00:00:00Z", null, null, null)
        );
    }
}
