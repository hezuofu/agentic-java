package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import io.agenticbox.sandbox.session.SandboxSessionStateVersions;
import io.agenticbox.tracing.CreateSpans;
import io.agenticbox.tracing.Tracing;
import io.agenticbox.tracing.TracingContext;
import io.agenticbox.tracing.Span;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SandboxRuntimeFinalizeTest {

    /** Tracing must be live, otherwise spans are no-ops and {@code endedAt} stays null. */
    @BeforeAll
    static void enableTracing() {
        Tracing.setTracingDisabled(false);
    }

    /** Counts created/closed sessions so finalize behaviour is observable. */
    private static final class FakeClient implements SandboxClient {
        private final List<String> created = new ArrayList<>();
        private final List<String> closed = new ArrayList<>();

        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            String id = "session-" + (created.size() + 1);
            created.add(id);
            return new FakeSession(id, () -> closed.add(id));
        }
    }

    private record FakeSession(String id, Runnable onClose)
        implements SandboxSession, SandboxSessionStateProvider {
        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String path) {
            return false;
        }

        @Override
        public byte[] createSnapshot() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
            onClose.run();
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            return new SandboxSessionStateEnvelope(
                SandboxSessionStateVersions.CURRENT,
                "fake",
                false,
                java.util.Map.of(),
                null,
                null,
                null,
                true,
                java.util.Map.of(),
                java.util.Map.of("sessionId", id)
            );
        }
    }

    @Test
    void finalizeQueuesNothingWithoutMemoryAndClosesSessions() {
        FakeClient client = new FakeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.prepareAgent("worker", null, null, List.of(), List.of("input"));
        // A span is only real inside a trace; outside one the provider hands back a no-op.
        Span<?> span = TracingContext.withTrace("finalize", trace -> CreateSpans.createAgentSpan());
        span.start();
        assertNull(span.endedAt());

        SandboxCleanupResult result = manager.finalizeRuntime(
            SandboxRuntimeFinalizeArgs.builder()
                .preserveSessionsForInterruption(false)
                .conversationId("conv-1")
                .agentSpan(span)
                .build());

        assertEquals(List.of("session-1"), client.closed);
        assertEquals(1, result.closedAgentKeys().size());
        assertNotNull(span.endedAt());
        assertTrue(manager.session("worker").isEmpty());
    }

    @Test
    void finalizeKeepsSessionsAndSpanWhenTheRunWasInterrupted() {
        FakeClient client = new FakeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.prepareAgent("worker", null, null, List.of(), List.of());
        // A span is only real inside a trace; outside one the provider hands back a no-op.
        Span<?> span = TracingContext.withTrace("finalize", trace -> CreateSpans.createAgentSpan());
        span.start();

        manager.finalizeRuntime(
            SandboxRuntimeFinalizeArgs.builder()
                .preserveSessionsForInterruption(true)
                .agentSpan(span)
                .build());

        assertTrue(client.closed.isEmpty());
        assertNull(span.endedAt());
        assertTrue(manager.session("worker").isPresent());
    }

    @Test
    void interruptedRunCanStillFinishTheAgentSpan() {
        FakeClient client = new FakeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.prepareAgent("worker", null, null, List.of(), List.of());
        // A span is only real inside a trace; outside one the provider hands back a no-op.
        Span<?> span = TracingContext.withTrace("finalize", trace -> CreateSpans.createAgentSpan());
        span.start();

        manager.finalizeRuntime(
            SandboxRuntimeFinalizeArgs.builder()
                .preserveSessionsForInterruption(true)
                .finishAgentSpanForInterruption(true)
                .agentSpan(span)
                .build());

        assertTrue(client.closed.isEmpty());
        assertNotNull(span.endedAt());
    }

    @Test
    void finalizeWithoutPreparedSessionsIsANoOp() {
        FakeClient client = new FakeClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);

        SandboxCleanupResult result = manager.finalizeRuntime(
            SandboxRuntimeFinalizeArgs.builder().runError(new IllegalStateException("boom")).build());

        assertTrue(client.closed.isEmpty());
        assertFalse(result.closedAgentKeys().stream().findAny().isPresent());
        assertTrue(result.closeErrors().isEmpty());
        assertFalse(result.hasCloseErrors());
    }
}
