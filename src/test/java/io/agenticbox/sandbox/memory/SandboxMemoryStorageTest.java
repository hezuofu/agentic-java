package io.agenticbox.sandbox.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

/** Memory file operations against a fake in-memory sandbox. */
class SandboxMemoryStorageTest {

    private static final SandboxMemoryLayout LAYOUT =
        SandboxMemoryLayout.of("memories", "memories/sessions", "summary.md");

    private FakeSession session;
    private SandboxMemoryStorage storage;

    @BeforeEach
    void setUp() {
        session = new FakeSession();
        storage = new SandboxMemoryStorage(session);
    }

    @Test
    void pathHelpersNormalizeSegments() {
        assertEquals("a/b", SandboxMemoryStorage.normalizeRelativePath("a//./b/"));
        assertEquals("a/b/c", SandboxMemoryStorage.joinRelativePaths("a", "", "b", "./c"));
        assertEquals("b", SandboxMemoryStorage.joinRelativePaths("", "b"));
        assertEquals("", SandboxMemoryStorage.joinRelativePaths("", "."));
    }

    @Test
    void ensureLayoutCreatesDirectoriesAndBootstrapFiles() {
        storage.ensureLayout(LAYOUT);

        assertTrue(session.commands.stream().anyMatch(c -> c.contains("mkdir -p -- 'memories/raw_memories'")));
        assertTrue(session.commands.stream().anyMatch(c -> c.contains("mkdir -p -- 'memories/rollout_summaries'")));
        assertTrue(session.commands.stream().anyMatch(c -> c.contains("mkdir -p -- 'memories/skills'")));
        assertEquals("", session.text("memories/MEMORY.md"));
        assertEquals("", session.text("memories/summary.md"));
    }

    @Test
    void appendJsonlAddsMissingNewlineSeparator() {
        session.files.put("memories/sessions/r1.jsonl", "{\"a\":1}".getBytes(StandardCharsets.UTF_8));

        storage.appendJsonl("memories/sessions/r1.jsonl", Map.of("b", 2));

        String content = session.text("memories/sessions/r1.jsonl");
        assertTrue(content.startsWith("{\"a\":1}\n"));
        assertTrue(content.endsWith("}\n"));
        assertEquals(2, content.strip().split("\n").length);
    }

    @Test
    void appendJsonlCreatesContentWhenFileMissing() {
        storage.appendJsonl("memories/sessions/r2.jsonl", Map.of("b", 2));

        String content = session.text("memories/sessions/r2.jsonl");
        assertNotNull(content);
        assertTrue(content.endsWith("\n"));
        assertFalse(content.startsWith("\n"));
    }

    @Test
    void readTextFallsBackToBackingStore() {
        MemoryStore.InMemory store = new MemoryStore.InMemory();
        store.writeText("memories/summary.md", "from store");
        SandboxMemoryStorage withStore = new SandboxMemoryStorage(session, store, null);

        assertEquals("from store", withStore.readText("memories/summary.md"));
        assertNull(storage.readText("memories/summary.md"));
    }

    @Test
    void writeRolloutArtifactsFormatsMetadataAndSummary() {
        String summaryFile = storage.writeRolloutArtifacts(
            LAYOUT, "r1", new MemoryRolloutArtifacts("did the thing", "Fix: Bot!", "raw text"),
            "2026-12-29T00:00:00Z", "completed");

        assertEquals("rollout_summaries/r1_fix-bot.md", summaryFile);
        String raw = session.text("memories/raw_memories/r1.md");
        assertTrue(raw.contains("rollout_id: r1"));
        assertTrue(raw.contains("rollout_path: memories/sessions/r1.jsonl"));
        assertTrue(raw.contains("rollout_summary_file: rollout_summaries/r1_fix-bot.md"));
        assertTrue(raw.contains("terminal_state: completed"));
        assertTrue(raw.contains("raw text"));
        assertTrue(session.text("memories/rollout_summaries/r1_fix-bot.md").contains("did the thing"));
    }

    @Test
    void selectionPrefersNewestAndReportsRetainedAndRemoved() {
        writeRawMemory("r-old", "2026-12-01T00:00:00Z");
        writeRawMemory("r-new", "2026-12-28T00:00:00Z");
        writeRawMemory("r-unknown", "unknown");
        storage.writePhaseTwoSelection("memories", List.of(
            new MemorySelectionItem("r-old", "2026-12-01T00:00:00Z", "p", "s.md", "completed"),
            new MemorySelectionItem("r-gone", "2026-11-01T00:00:00Z", "p", "s.md", "failed")));

        MemorySelectionItem.PhaseTwoInputSelection selection =
            storage.buildPhaseTwoInputSelection("memories", 2);

        assertEquals(List.of("r-new", "r-old"), selection.selected().stream()
            .map(MemorySelectionItem::rolloutId).toList());
        assertEquals(java.util.Set.of("r-old"), selection.retainedRolloutIds());
        assertEquals(List.of("r-gone"), selection.removed().stream()
            .map(MemorySelectionItem::rolloutId).toList());
    }

    @Test
    void rebuildRawMemoriesJoinsSelectedChunks() {
        writeRawMemory("r1", "2026-12-01T00:00:00Z");
        writeRawMemory("r2", "2026-12-02T00:00:00Z");
        List<MemorySelectionItem> selected = List.of(
            new MemorySelectionItem("r1", "2026-12-01T00:00:00Z", "p", "s.md", "completed"),
            new MemorySelectionItem("r2", "2026-12-02T00:00:00Z", "p", "s.md", "completed"));

        assertTrue(storage.rebuildRawMemories("memories", selected));

        String combined = session.text("memories/raw_memories.md");
        assertTrue(combined.contains("\n\n"));
        assertTrue(combined.contains("rollout_id: r1"));
        assertTrue(combined.contains("rollout_id: r2"));
    }

    @Test
    void rebuildRawMemoriesReturnsFalseWhenNothingSelected() {
        assertFalse(storage.rebuildRawMemories("memories", List.of()));
        assertNull(session.text("memories/raw_memories.md"));
    }

    @Test
    void writePhaseTwoSelectionUsesSnakeCaseSchema() {
        storage.writePhaseTwoSelection("memories", List.of(
            new MemorySelectionItem("r1", "2026-12-01T00:00:00Z", "memories/sessions/r1.jsonl",
                "rollout_summaries/r1_fix.md", "completed")));

        String json = session.text("memories/phase_two_selection.json");
        assertTrue(json.contains("\"version\" : 1"));
        assertTrue(json.contains("\"rollout_id\" : \"r1\""));
        assertTrue(json.contains("\"rollout_summary_file\" : \"rollout_summaries/r1_fix.md\""));
        assertTrue(json.contains("\"terminal_state\" : \"completed\""));
    }

    @Test
    void consolidateWritesRawMemoriesAndSelection() {
        writeRawMemory("r1", "2026-12-01T00:00:00Z");

        storage.consolidate(LAYOUT, 4);

        assertNotNull(session.text("memories/raw_memories.md"));
        assertNotNull(session.text("memories/phase_two_selection.json"));
    }

    @Test
    void rolloutSlugNormalizationMatchesTsRules() {
        assertEquals("fix-bot", SandboxMemoryStorage.normalizeRolloutSlug("Fix: Bot!"));
        assertEquals("rollout", SandboxMemoryStorage.normalizeRolloutSlug("   "));
        assertEquals("a-b", SandboxMemoryStorage.normalizeRolloutSlug("--a--b--"));
    }

    private void writeRawMemory(String rolloutId, String updatedAt) {
        storage.writeText("memories/raw_memories/" + rolloutId + ".md", String.join("\n",
            "rollout_id: " + rolloutId,
            "updated_at: " + updatedAt,
            "rollout_path: memories/sessions/" + rolloutId + ".jsonl",
            "rollout_summary_file: rollout_summaries/" + rolloutId + ".md",
            "terminal_state: completed",
            "",
            "raw memory for " + rolloutId,
            ""));
    }

    private static final class FakeSession implements SandboxSession {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final List<String> commands = new ArrayList<>();

        String text(String path) {
            byte[] data = files.get(SandboxMemoryStorage.normalizeRelativePath(path));
            return data == null ? null : new String(data, StandardCharsets.UTF_8);
        }

        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            commands.add(args.cmd());
            return SandboxExecResult.builder().exitCode(0).build();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            return files.get(SandboxMemoryStorage.normalizeRelativePath(path));
        }

        @Override
        public void writeFile(String path, byte[] content) {
            files.put(SandboxMemoryStorage.normalizeRelativePath(path), content);
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            String prefix = SandboxMemoryStorage.normalizeRelativePath(path);
            List<SandboxDirectoryEntry> entries = new ArrayList<>();
            for (String file : files.keySet()) {
                if (file.startsWith(prefix + "/")) {
                    String rest = file.substring(prefix.length() + 1);
                    if (!rest.contains("/")) {
                        entries.add(SandboxDirectoryEntry.of(rest, file, SandboxDirectoryEntry.Type.FILE));
                    }
                }
            }
            return entries;
        }

        @Override
        public boolean exists(String path) {
            return files.containsKey(SandboxMemoryStorage.normalizeRelativePath(path));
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
