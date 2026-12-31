package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.events.SandboxEvent;
import io.agenticbox.sandbox.events.SandboxEventPhase;
import io.agenticbox.sandbox.events.SandboxEvents;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.StartableSandboxSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The span sequence a normal turn produces, mirroring {@code withSandboxSpan} usage in
 * {@code runtime/manager.ts}: prepare (&rarr; create &rarr; start), then cleanup (&rarr; shutdown).
 */
class SandboxRuntimeSpanSequenceTest {

    private static final class StartableSession implements SandboxSession, StartableSandboxSession {
        private boolean running;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public void start(String reason) {
            running = true;
        }

        @Override
        public Boolean running() {
            return running;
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
            return true;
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
        public void close() {}
    }

    private static final class Client implements SandboxClient {
        private final SandboxSession session;

        Client(SandboxSession session) {
            this.session = session;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            return session;
        }
    }

    private final List<SandboxEvent> events = new ArrayList<>();
    private final List<String> startedSpans = new ArrayList<>();

    private Runnable attachSink() {
        return SandboxEvents.addSink((SandboxEvent event) -> {
            events.add(event);
            if (event.phase() == SandboxEventPhase.START) {
                startedSpans.add(event.name());
            }
        });
    }

    /** Data carried by the last start event of {@code spanName}. */
    private Map<String, Object> startDataOf(String spanName) {
        Map<String, Object> found = Map.of();
        for (SandboxEvent event : events) {
            if (event.phase() == SandboxEventPhase.START && spanName.equals(event.name())) {
                found = event.data();
            }
        }
        return found;
    }

    @AfterEach
    void detach() {
        SandboxEvents.clearSinks();
    }

    @Test
    void aPreparedAgentOpensItsSpansInTheReferenceOrder() {
        Runnable detachSink = attachSink();
        try {
            SandboxRuntimeManager manager =
                new SandboxRuntimeManager(new Client(new StartableSession()));

            manager.prepareAgent("writer", Manifest.create(), null, List.of(), List.of());

            assertEquals(List.of("sandbox.prepare_agent", "sandbox.create_session", "sandbox.start"),
                startedSpans,
                "prepare wraps create, and the session is booted inside preparation");
            assertEquals(Map.of("agent_name", "writer"), startDataOf("sandbox.prepare_agent"));
            assertEquals(Map.of("agent_name", "writer", "backend_id", "stub"),
                startDataOf("sandbox.create_session"));
            assertEquals(Map.of("agent_name", "writer"), startDataOf("sandbox.start"));
        } finally {
            detachSink.run();
        }
    }

    @Test
    void cleanupOpensTheBatchSpanBeforeEachSessionShutdown() {
        Runnable detachSink = attachSink();
        try {
            SandboxRuntimeManager manager =
                new SandboxRuntimeManager(new Client(new StartableSession()));
            manager.prepareAgent("writer", Manifest.create(), null, List.of(), List.of());
            startedSpans.clear();

            manager.cleanup(false);

            assertEquals(List.of("sandbox.cleanup", "sandbox.cleanup_sessions", "sandbox.shutdown"),
                startedSpans,
                "the batch span wraps the per-session shutdown");
            assertEquals(Map.of("session_count", 1), startDataOf("sandbox.cleanup_sessions"));
            assertEquals(Map.of("agent_name", "writer"), startDataOf("sandbox.shutdown"));
        } finally {
            detachSink.run();
        }
    }

    @Test
    void cleanupWithNothingToDoSkipsTheSpans() {
        Runnable detachSink = attachSink();
        try {
            SandboxRuntimeManager manager =
                new SandboxRuntimeManager(new Client(new StartableSession()));

            manager.cleanup(false);

            assertTrue(startedSpans.isEmpty(),
                "a manager that never started a session has no cleanup work to trace");
        } finally {
            detachSink.run();
        }
    }
}
