package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.capabilities.MemoryArgs;
import io.agenticbox.sandbox.capabilities.MemoryCapability;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.memory.MemoryRolloutArtifacts;
import io.agenticbox.sandbox.memory.SandboxMemoryGenerationManager;
import io.agenticbox.sandbox.memory.SandboxMemoryLayout;
import io.agenticbox.sandbox.memory.SandboxMemoryRollouts;
import io.agenticbox.sandbox.memory.SandboxMemoryStore;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Rollout enqueue: {@code sandbox.memory.enqueue_rollout} writes the JSONL record and queues it. */
class SandboxMemoryEnqueueTest {

    /** Map-backed session; the layout bootstrap's mkdir calls go through execCommand. */
    private static class MapSession implements SandboxSession {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final List<ExecCommandArgs> execCalls = new ArrayList<>();

        String text(String path) {
            byte[] data = files.get(path);
            return data == null ? null : new String(data, StandardCharsets.UTF_8);
        }

        @Override
        public String backendId() {
            return "map";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            execCalls.add(args);
            return SandboxExecResult.builder().output("").exitCode(0).build();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            return files.get(path);
        }

        @Override
        public void writeFile(String path, byte[] content) {
            files.put(path, content);
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            return List.of();
        }

        @Override
        public boolean exists(String path) {
            return files.containsKey(path);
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
        }
    }

    private static final class NoopStore implements SandboxMemoryStore {
        @Override
        public String readTranscript(SandboxMemoryLayout layout, String rolloutId) {
            return null;
        }

        @Override
        public void writeArtifacts(SandboxMemoryLayout layout, String rolloutId,
            MemoryRolloutArtifacts artifacts) {
        }

        @Override
        public void consolidate(SandboxMemoryLayout layout, int maxRawMemories) {
        }
    }

    private static final class MapClient implements SandboxClient {
        final MapSession session = new MapSession();

        @Override
        public String backendId() {
            return "map";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            return session;
        }
    }

    private static SandboxMemoryRollouts.RolloutSource source() {
        return new SandboxMemoryRollouts.RolloutSource(
            List.of(Map.of("role", "user", "content", "hi")),
            List.of(Map.of("role", "assistant", "content", "hello")),
            List.of(),
            SandboxMemoryRollouts.STEP_FINAL_OUTPUT,
            "hello",
            null);
    }

    @BeforeEach
    void resetRegistry() {
        SandboxMemoryGenerationManager.resetRegistryForTests();
    }

    @Test
    void enqueueStateWritesSnakeCaseRecordAndQueuesRollout() {
        MapSession session = new MapSession();
        SandboxMemoryGenerationManager manager = SandboxMemoryGenerationManager.getOrCreate(
            session, SandboxMemoryLayout.of("memories", "sessions", "memory_summary.md"),
            new io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig(
                "gpt-5.4-mini", "gpt-5.4", null, 256, 500),
            null, null, new NoopStore());

        manager.enqueueState(source(), "conv-1", null, null, null, null);

        assertTrue(manager.pendingRolloutIds().contains("conv-1"));
        String record = session.text("sessions/conv-1.jsonl");
        assertNotNull(record);
        assertTrue(record.contains("\"rollout_id\":\"conv-1\""));
        assertTrue(record.contains("\"updated_at\""));
        assertTrue(record.contains("\"terminal_metadata\""));
        assertTrue(record.contains("\"generated_items\""));
        assertTrue(record.contains("\"final_output\":\"hello\""));
        assertFalse(record.contains("updatedAt"));
    }

    @Test
    void rolloutIdFallsBackToSdkSessionThenGeneratedId() {
        MapSession session = new MapSession();
        SandboxMemoryGenerationManager manager = SandboxMemoryGenerationManager.getOrCreate(
            session, SandboxMemoryLayout.of("memories", "sessions", "memory_summary.md"),
            new io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig(
                "gpt-5.4-mini", "gpt-5.4", null, 256, 500),
            null, null, new NoopStore());

        manager.enqueueState(source(), null, "sdk-9", null, null, null);
        assertTrue(manager.pendingRolloutIds().contains("sdk-9"));

        manager.enqueueState(source(), null, null, null, null, null);
        assertEquals(2, manager.pendingRolloutIds().size());
    }

    @Test
    void enqueueIsNoOpOnceFlushed() {
        MapSession session = new MapSession();
        SandboxMemoryGenerationManager manager = SandboxMemoryGenerationManager.getOrCreate(
            session, SandboxMemoryLayout.of("memories", "sessions", "memory_summary.md"),
            new io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig(
                "gpt-5.4-mini", "gpt-5.4", null, 256, 500),
            null, null, new NoopStore());

        manager.flush();
        assertTrue(manager.isStopped());

        manager.enqueueState(source(), "conv-late", null, null, null, null);
        assertTrue(manager.pendingRolloutIds().isEmpty());
        assertEquals(null, session.text("sessions/conv-late.jsonl"));
    }

    @Test
    void runtimeManagerEnqueuesForAGenerationCapability() {
        MapClient client = new MapClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        MemoryCapability memory = new MemoryCapability(MemoryArgs.readAndGenerate());
        SandboxPreparedAgent prepared = manager.prepareAgent(
            "memory-agent", null, null, SandboxCapabilities.ofAll(List.of(memory)), List.of());

        manager.enqueueMemoryGeneration(prepared.activeMemory(), source(), "conv-2", null, null,
            null, null);

        assertNotNull(client.session.text("sessions/conv-2.jsonl"));
    }

    @Test
    void runtimeManagerIgnoresAgentsWithoutGeneration() {
        MapClient client = new MapClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        MemoryCapability readOnly = new MemoryCapability(MemoryArgs.readOnly());
        SandboxPreparedAgent prepared = manager.prepareAgent(
            "reader", null, null, SandboxCapabilities.ofAll(List.of(readOnly)), List.of());

        manager.enqueueMemoryGeneration(prepared.activeMemory(), source(), "conv-3", null, null,
            null, null);

        assertFalse(client.session.files.containsKey("sessions/conv-3.jsonl"));
    }

    @Test
    void preStopHookFlushesQueuedRollouts() throws Exception {
        MapSession session = new MapSession();
        SandboxMemoryLayout layout = SandboxMemoryLayout.of("memories", "sessions", "memory_summary.md");
        SandboxMemoryGenerationManager manager = SandboxMemoryGenerationManager.getOrCreate(
            session, layout,
            new io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig(
                "gpt-5.4-mini", "gpt-5.4", null, 256, 500),
            null,
            new io.agenticbox.sandbox.memory.SandboxMemoryPhaseRunner() {
                @Override
                public io.agenticbox.sandbox.memory.MemoryRolloutArtifacts extract(
                    String rolloutId, String transcript,
                    io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig config) {
                    return new io.agenticbox.sandbox.memory.MemoryRolloutArtifacts(
                        "summary text", "slug", "raw memory");
                }

                @Override
                public void consolidate(
                    io.agenticbox.sandbox.memory.SandboxMemoryLayout ignored,
                    io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig config) {
                }
            },
            new io.agenticbox.sandbox.memory.SandboxMemoryStorage(session));

        manager.enqueueState(source(), "conv-9", null, null, null, null);
        assertTrue(manager.pendingRolloutIds().contains("conv-9"));

        // Closing the session runs the pre-stop hook, which flushes generation.
        SessionLifecycle.runPreStopHooks(session);

        assertTrue(manager.isStopped());
        assertTrue(manager.pendingRolloutIds().isEmpty());
        assertNotNull(session.text("memories/raw_memories/conv-9.md"));
        assertNotNull(session.text("memories/rollout_summaries/conv-9_slug.md"));
    }

    @Test
    void cleanupRunsPreStopHooksAndClosesTheSession() {
        MapClient client = new MapClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.prepareAgent("worker", null, null, List.of(), List.of());

        java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();
        SessionLifecycle.register(client.session, runs::incrementAndGet);

        manager.closeOwnedSessions();

        assertEquals(1, runs.get());
    }
}



