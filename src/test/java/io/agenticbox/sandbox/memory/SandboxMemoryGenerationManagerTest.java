package io.agenticbox.sandbox.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Memory generation queue semantics; no model calls, no live sandbox. */
class SandboxMemoryGenerationManagerTest {

    private static final SandboxMemoryLayout LAYOUT =
        SandboxMemoryLayout.of("memories", "memories/sessions", "memories/summary.md");
    private static final SandboxMemoryGenerateConfig CONFIG =
        new SandboxMemoryGenerateConfig("phase-one", "phase-two", "be brief", 8, 20);

    private StubSession session;
    private RecordingStore store;
    private RecordingRunner runner;

    @BeforeEach
    void setUp() {
        SandboxMemoryGenerationManager.resetRegistryForTests();
        session = new StubSession();
        store = new RecordingStore();
        runner = new RecordingRunner();
    }

    @Test
    void layoutNormalizesSegmentsAndBuildsPaths() {
        SandboxMemoryLayout messy = SandboxMemoryLayout.of("a//b/./c", "d/", "/e");

        assertEquals("a/b/c", messy.memoriesDir());
        assertEquals("d", messy.sessionsDir());
        assertEquals("e", messy.summaryFile());
        assertEquals(LAYOUT.key(), SandboxMemoryLayout.of("memories/", "memories/sessions", "./memories/summary.md").key());
        assertEquals("memories/sessions/r1.jsonl", LAYOUT.rolloutTranscriptPath("r1"));
        assertEquals("memories/raw_memories/r1.md", LAYOUT.rawMemoryPath("r1"));
        assertEquals("memories/rollout_summaries/r1_fix.md", LAYOUT.rolloutSummaryPath("r1", "fix"));
    }

    @Test
    void artifactsValidationMirrorsTsRules() {
        assertFalse(new MemoryRolloutArtifacts(" ", null, "").validate());
        assertThrows(UserError.class, () -> new MemoryRolloutArtifacts("summary", "", "raw").validate());
        assertTrue(new MemoryRolloutArtifacts("summary", "slug", "raw").validate());
    }

    @Test
    void configSignatureIsStableAndDefaultsAreApplied() {
        SandboxMemoryGenerateConfig same =
            new SandboxMemoryGenerateConfig("phase-one", "phase-two", "be brief", 8, 20);
        assertEquals(CONFIG.signature(), same.signature());

        SandboxMemoryGenerateConfig sparse =
            new SandboxMemoryGenerateConfig("phase-one", "phase-two", null, null, null);
        assertEquals(256, sparse.consolidationLimit());
        assertEquals(500, sparse.phaseTwoTurns());
    }

    @Test
    void generationRequiresEnabledConfig() {
        assertThrows(
            UserError.class,
            () -> SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, null, null, runner, store)
        );
    }

    @Test
    void sameLayoutReturnsTheSameManagerAndUpdatesContext() {
        SandboxMemoryGenerationManager first =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, "1000", runner, store);
        SandboxMemoryGenerationManager second =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, "2000", runner, store);

        assertSame(first, second);
        assertEquals("2000", second.runAs());
    }

    @Test
    void differentConfigOnSameLayoutIsRejected() {
        SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        SandboxMemoryGenerateConfig other =
            new SandboxMemoryGenerateConfig("phase-one", "phase-two-other", null, null, null);

        assertThrows(
            UserError.class,
            () -> SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, other, null, runner, store)
        );
    }

    @Test
    void sharedDirectoriesAcrossLayoutsAreRejected() {
        SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        SandboxMemoryLayout conflicting =
            SandboxMemoryLayout.of("memories", "other-sessions", "other-summary.md");

        UserError error = assertThrows(
            UserError.class,
            () -> SandboxMemoryGenerationManager.getOrCreate(session, conflicting, CONFIG, null, runner, store)
        );
        assertTrue(error.getMessage().contains("memoriesDir=memories"));
    }

    @Test
    void enqueueAfterStopIsIgnored() {
        SandboxMemoryGenerationManager manager =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        manager.flush();

        manager.enqueueRollout("late");

        assertTrue(manager.isStopped());
        assertTrue(manager.pendingRolloutIds().isEmpty());
    }

    @Test
    void flushExtractsArtifactsAndConsolidates() {
        SandboxMemoryGenerationManager manager =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        store.transcripts.put("r1", "{\"terminal_metadata\":{}}");
        store.transcripts.put("r2", "{\"terminal_metadata\":{}}");
        manager.enqueueRollout("r2");
        manager.enqueueRollout("r1");

        manager.flush();

        assertEquals(List.of("r1", "r2"), runner.extractedRolloutIds);
        assertEquals(1, runner.consolidateCalls);
        assertEquals(List.of("r1", "r2"), store.writtenRolloutIds);
        assertTrue(manager.pendingRolloutIds().isEmpty());
        assertTrue(manager.lastFlushFailures().isEmpty());
    }

    @Test
    void flushSkipsPhaseTwoWhenNoArtifactsWereWritten() {
        SandboxMemoryGenerationManager manager =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        store.transcripts.put("r1", "{}");
        runner.artifacts = new MemoryRolloutArtifacts("", "", "");
        manager.enqueueRollout("r1");

        manager.flush();

        assertEquals(0, runner.consolidateCalls);
        assertTrue(store.writtenRolloutIds.isEmpty());
    }

    @Test
    void missingTranscriptIsReportedButDoesNotAbortTheBatch() {
        SandboxMemoryGenerationManager manager =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        store.transcripts.put("r2", "{}");
        manager.enqueueRollout("r1");
        manager.enqueueRollout("r2");

        manager.flush();

        assertEquals(List.of("r2"), runner.extractedRolloutIds);
        assertEquals(1, manager.lastFlushFailures().size());
        assertTrue(manager.lastFlushFailures().get(0).getMessage().contains("r1.jsonl"));
    }

    @Test
    void phaseOneFailureIsIsolatedPerRollout() {
        SandboxMemoryGenerationManager manager =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        store.transcripts.put("r1", "{}");
        store.transcripts.put("r2", "{}");
        runner.failOn = "r1";
        manager.enqueueRollout("r1");
        manager.enqueueRollout("r2");

        manager.flush();

        assertEquals(List.of("r1", "r2"), runner.extractedRolloutIds);
        assertEquals(1, manager.lastFlushFailures().size());
        assertEquals(List.of("r2"), store.writtenRolloutIds);
    }

    @Test
    void phaseTwoFailureIsCollected() {
        SandboxMemoryGenerationManager manager =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        store.transcripts.put("r1", "{}");
        runner.failConsolidation = true;
        manager.enqueueRollout("r1");

        manager.flush();

        assertEquals(1, manager.lastFlushFailures().size());
        assertTrue(manager.lastFlushFailures().get(0).getMessage().contains("consolidate boom"));
    }

    @Test
    void secondFlushDoesNothing() {
        SandboxMemoryGenerationManager manager =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        store.transcripts.put("r1", "{}");
        manager.enqueueRollout("r1");
        manager.flush();

        manager.flush();

        assertEquals(1, runner.extractedRolloutIds.size());
    }

    @Test
    void stoppedManagerIsRebuiltOnNextRequest() {
        SandboxMemoryGenerationManager first =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);
        first.flush();

        SandboxMemoryGenerationManager second =
            SandboxMemoryGenerationManager.getOrCreate(session, LAYOUT, CONFIG, null, runner, store);

        assertFalse(second == first);
        assertFalse(second.isStopped());
    }

    private static final class RecordingStore implements SandboxMemoryStore {
        final Map<String, String> transcripts = new LinkedHashMap<>();
        final List<String> writtenRolloutIds = new ArrayList<>();
        int consolidateCalls;

        @Override
        public String readTranscript(SandboxMemoryLayout layout, String rolloutId) {
            return transcripts.get(rolloutId);
        }

        @Override
        public void writeArtifacts(
            SandboxMemoryLayout layout, String rolloutId, MemoryRolloutArtifacts artifacts
        ) {
            writtenRolloutIds.add(rolloutId);
        }

        @Override
        public void consolidate(SandboxMemoryLayout layout, int maxRawMemories) {
            consolidateCalls++;
        }
    }

    private static final class RecordingRunner implements SandboxMemoryPhaseRunner {
        final List<String> extractedRolloutIds = new ArrayList<>();
        MemoryRolloutArtifacts artifacts =
            new MemoryRolloutArtifacts("summary", "slug", "raw");
        String failOn;
        boolean failConsolidation;
        int consolidateCalls;

        @Override
        public MemoryRolloutArtifacts extract(
            String rolloutId, String transcript, SandboxMemoryGenerateConfig config
        ) {
            extractedRolloutIds.add(rolloutId);
            if (rolloutId.equals(failOn)) {
                throw new IllegalStateException("extract boom");
            }
            return artifacts;
        }

        @Override
        public void consolidate(SandboxMemoryLayout layout, SandboxMemoryGenerateConfig config) {
            consolidateCalls++;
            if (failConsolidation) {
                throw new IllegalStateException("consolidate boom");
            }
        }
    }

    private static final class StubSession implements SandboxSession {
        @Override
        public String backendId() {
            return "stub";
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
        public void close() {
        }
    }
}
