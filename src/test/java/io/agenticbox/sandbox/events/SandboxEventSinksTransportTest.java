package io.agenticbox.sandbox.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** HTTP and JSONL sink flavours over the explicit transport SPI. */
class SandboxEventSinksTransportTest {

    private static SandboxEvent event() {
        return new SandboxEvent("exec", SandboxEventPhase.START, "2026-12-29T00:00:00Z",
                Map.of("cmd", "ls"), null, null);
    }

    @Test
    void jsonlWriterReceivesOneTrailingNewline() throws Exception {
        List<String> lines = new ArrayList<>();
        SandboxEventSink sink = SandboxEventSinks.jsonl((SandboxJsonlEventWriter) lines::add);

        sink.accept(event());

        assertEquals(1, lines.size());
        assertTrue(lines.get(0).endsWith("\n"));
        assertTrue(lines.get(0).contains("sandbox_operation"));
    }

    @Test
    void jsonlWriterFailuresPropagate() {
        SandboxEventSink sink = SandboxEventSinks.jsonl((SandboxJsonlEventWriter) line -> {
            throw new IllegalStateException("disk full");
        });

        var error = assertThrows(IllegalStateException.class, () -> sink.accept(event()));
        assertEquals("disk full", error.getMessage());
    }

    @Test
    void httpSinkPostsJsonWithMergedHeaders() throws Exception {
        AtomicReference<SandboxHttpEventRequest> seen = new AtomicReference<>();
        SandboxEventSink sink = SandboxEventSinks.http(new SandboxHttpEventSinkOptions(
                "https://example.test/events",
                (endpoint, request) -> {
                    assertEquals("https://example.test/events", endpoint);
                    seen.set(request);
                    return SandboxHttpEventResponse.ok(204);
                },
                Map.of("authorization", "token")));

        sink.accept(event());

        assertEquals("POST", seen.get().method());
        assertEquals("application/json", seen.get().headers().get("content-type"));
        assertEquals("token", seen.get().headers().get("authorization"));
        assertTrue(seen.get().body().contains("\"name\":\"exec\"") || seen.get().body().contains("exec"));
    }

    @Test
    void httpSinkReportsTheBodyWhenAvailable() {
        SandboxEventSink sink = SandboxEventSinks.http(new SandboxHttpEventSinkOptions(
                "https://example.test/events",
                (endpoint, request) -> SandboxHttpEventResponse.failure(503, "Service Unavailable",
                        () -> "overloaded"),
                Map.of()));

        var error = assertThrows(IllegalStateException.class, () -> sink.accept(event()));
        assertEquals("Sandbox event HTTP sink failed with status 503: overloaded",
                error.getMessage());
    }

    @Test
    void httpSinkFallsBackToTheStatusTextWhenTheBodyFails() {
        SandboxEventSink sink = SandboxEventSinks.http(new SandboxHttpEventSinkOptions(
                "https://example.test/events",
                (endpoint, request) -> SandboxHttpEventResponse.failure(500, "Boom", () -> {
                    throw new RuntimeException("stream closed");
                }),
                Map.of()));

        assertEquals("Sandbox event HTTP sink failed with status 500: Boom",
                assertThrows(IllegalStateException.class, () -> sink.accept(event())).getMessage());
    }

    @Test
    void missingFetchFailsOnFirstUse() {
        SandboxEventSink sink = SandboxEventSinks.http(new SandboxHttpEventSinkOptions(
                "https://example.test/events", null, Map.of()));

        assertEquals("No fetch implementation is available for the sandbox HTTP event sink.",
                assertThrows(IllegalStateException.class, () -> sink.accept(event())).getMessage());
    }

    @Test
    void optionsValidateTheEndpointAndFreezeHeaders() {
        assertThrows(IllegalArgumentException.class,
                () -> new SandboxHttpEventSinkOptions(" ", null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> SandboxEventSinks.http(
                (SandboxHttpEventSinkOptions) null));

        var options = SandboxHttpEventSinkOptions.of("https://example.test", null);
        assertEquals(Map.of(), options.headers());
        assertThrows(UnsupportedOperationException.class,
                () -> options.headers().put("x", "y"));
    }

    @Test
    void requestAddsTheContentTypeWithoutMutatingTheOriginal() {
        var base = SandboxHttpEventRequest.jsonPost(Map.of("x", "1"), "{}");
        var merged = base.withJsonContentType();

        assertEquals(Map.of("x", "1"), base.headers());
        assertEquals("application/json", merged.headers().get("content-type"));
        assertEquals("1", merged.headers().get("x"));
        assertEquals("{}", merged.body());
    }

    @Test
    void responseValidatesStatusAndRejectsNullDetail() {
        assertThrows(IllegalArgumentException.class,
                () -> new SandboxHttpEventResponse(true, 0, null, null));
        assertEquals("", SandboxHttpEventResponse.ok(200).errorDetail());
        assertEquals(": bad", SandboxHttpEventResponse.failure(400, null, () -> "bad").errorDetail());
    }
}
