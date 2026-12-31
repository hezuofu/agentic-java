package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.memory.MemoryStore;
import io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig;
import io.agenticbox.sandbox.memory.SandboxMemoryLayout;
import io.agenticbox.sandbox.memory.SandboxMemoryReadConfig;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Config normalization, manifest entries and summary reads of the memory capability. */
class MemoryCapabilityTest {

    /** In-memory session: files live in a map, exec records calls and returns a canned payload. */
    private static class MemorySession implements SandboxSession {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final List<ExecCommandArgs> execCalls = new ArrayList<>();
        String execOutput = "";
        boolean readFileUnsupported;

        void put(String path, String content) {
            files.put(path, content.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public String backendId() {
            return "memory-stub";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            execCalls.add(args);
            return SandboxExecResult.builder().output(execOutput).exitCode(0).build();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            if (readFileUnsupported) {
                throw new UnsupportedOperationException();
            }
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

    /** Session that can stage manifest entries, used by the store hydration path. */
    private static final class MaterializingSession extends MemorySession
            implements SandboxEntryMaterializer {
        final Map<String, Entry> materialized = new LinkedHashMap<>();

        @Override
        public void materializeEntry(String path, Entry entry) {
            materialized.put(path, entry);
            if (entry instanceof FileEntry file) {
                put(path, file.content());
            }
        }
    }

    private static MemoryCapability readCapability() {
        return new MemoryCapability(MemoryArgs.readOnly());
    }

    @Test
    void requiresAtLeastOneSide() {
        UserError error = assertThrows(UserError.class, MemoryCapability::new);
        assertEquals("Memory requires at least one of `read` or `generate`.", error.getMessage());

        UserError disabled = assertThrows(UserError.class, () -> new MemoryCapability(
            new MemoryArgs(Boolean.FALSE, Boolean.FALSE, null, null, null)));
        assertEquals("Memory requires at least one of `read` or `generate`.", disabled.getMessage());
    }

    @Test
    void readDefaultsEnableLiveUpdate() {
        MemoryCapability capability = readCapability();
        assertEquals("memory", capability.type());
        assertEquals(true, capability.read().enabled());
        assertEquals(true, capability.read().liveUpdate());
        assertEquals(SetHolder.of("filesystem", "shell"), capability.requiredCapabilityTypes());

        MemoryCapability noLiveUpdate = new MemoryCapability(new MemoryArgs(
            Map.of("liveUpdate", false), null, null, null, null));
        assertEquals(false, noLiveUpdate.read().liveUpdate());
        assertEquals(SetHolder.of("shell"), noLiveUpdate.requiredCapabilityTypes());
    }

    @Test
    void generateOnlyNeedsNoDependencies() {
        MemoryCapability capability = new MemoryCapability(
            new MemoryArgs(null, Boolean.TRUE, null, null, null));
        assertNull(capability.read());
        assertNotNull(capability.generate());
        assertEquals(SetHolder.of(), capability.requiredCapabilityTypes());
    }

    @Test
    void generateConfigCarriesPhaseModelSettings() {
        MemoryCapability capability = new MemoryCapability(new MemoryArgs(null, Map.of(
                "phaseOneModelSettings", Map.of("temperature", 0.2),
                "phaseTwoModelSettings", Map.of("maxTokens", 4096, "parallelToolCalls", false)),
            null, null, null));

        SandboxMemoryGenerateConfig config = capability.generate();

        assertNotNull(config.phaseOneModelSettings());
        assertEquals(0.2, config.phaseOneModelSettings().temperature());
        assertEquals(4096, config.phaseTwoModelSettings().maxTokens());
        assertEquals(false, config.phaseTwoModelSettings().parallelToolCalls());

        SandboxMemoryGenerateConfig withoutSettings = new SandboxMemoryGenerateConfig(
            MemoryCapability.DEFAULT_PHASE_ONE_MODEL, MemoryCapability.DEFAULT_PHASE_TWO_MODEL,
            null, SandboxMemoryGenerateConfig.DEFAULT_CONSOLIDATION_LIMIT,
            SandboxMemoryGenerateConfig.DEFAULT_PHASE_TWO_MAX_TURNS);
        assertNotEquals(withoutSettings.signature(), config.signature());
    }

    @Test
    void generateRejectsNonSettingsValue() {
        assertThrows(UserError.class, () -> new MemoryCapability(new MemoryArgs(null, Map.of(
                "phaseOneModelSettings", "fast"), null, null, null)));
    }

    @Test
    void processManifestAddsLayoutDirectories() {
        MemoryCapability capability = readCapability();
        Manifest manifest = capability.processManifest(Manifest.create());
        assertTrue(manifest.entries().containsKey("memories"));
        assertFalse(manifest.entries().containsKey("sessions"));

        MemoryCapability generating = new MemoryCapability(new MemoryArgs(
            null, Boolean.TRUE, SandboxMemoryLayout.of("notes", "runs", "summary.md"), null, null));
        Manifest withGenerate = generating.processManifest(Manifest.create());
        assertTrue(withGenerate.entries().containsKey("notes"));
        assertTrue(withGenerate.entries().containsKey("runs"));
    }

    @Test
    void processManifestSkipsOverlappingEntries() {
        Manifest manifest = Manifest.builder()
            .entries(Map.of("memories/raw_memories", FileEntry.of("x")))
            .build();
        Manifest result = readCapability().processManifest(manifest);
        assertFalse(result.entries().containsKey("memories"));
        assertEquals(1, result.entries().size());
    }

    @Test
    void instructionsAreNullWithoutSummary() {
        MemoryCapability capability = (MemoryCapability) readCapability().bind(new MemorySession());
        assertNull(capability.instructions(Manifest.create()));
    }

    @Test
    void instructionsRenderSummaryFromSandboxFile() {
        MemorySession session = new MemorySession();
        session.put("memories/memory_summary.md", "  remember the milk  ");
        MemoryCapability capability = (MemoryCapability) readCapability().bind(session);

        String instructions = capability.instructions(Manifest.create());
        assertNotNull(instructions);
        assertTrue(instructions.contains("remember the milk"));
        assertTrue(instructions.contains("memories"));
    }

    @Test
    void shellSummaryReadUsesBoundRunAsUser() {
        MemorySession session = new MemorySession();
        session.put("memories/memory_summary.md", "shell body");
        session.readFileUnsupported = true;
        session.execOutput = MemoryCapability.MEMORY_BEGIN_MARKER + "\nshell body\n"
                + MemoryCapability.MEMORY_END_MARKER;
        MemoryCapability capability =
                (MemoryCapability) readCapability().bind(session).bindRunAs("alice");

        String instructions = capability.instructions(Manifest.create());

        assertNotNull(instructions);
        assertTrue(instructions.contains("shell body"));
        assertEquals("alice", session.execCalls.get(0).runAs());
    }

    @Test
    void instructionsFallBackToBackingStore() {
        MemoryStore.InMemory store = new MemoryStore.InMemory();
        store.writeText("memories/memory_summary.md", "from the store");
        MemoryCapability capability = (MemoryCapability) new MemoryCapability(
            MemoryArgs.readOnly().withStore(store)).bind(new MemorySession());

        String instructions = capability.instructions(Manifest.create());
        assertNotNull(instructions);
        assertTrue(instructions.contains("from the store"));
    }

    @Test
    void instructionsUseShellWhenReadFileIsUnsupported() {
        MemorySession session = new MemorySession();
        session.put("memories/memory_summary.md", "shell body");
        session.readFileUnsupported = true;
        session.execOutput = "<noise>\n" + MemoryCapability.MEMORY_BEGIN_MARKER
            + "\nshell body\n" + MemoryCapability.MEMORY_END_MARKER + "\n<more noise>";
        MemoryCapability capability = (MemoryCapability) readCapability().bind(session);

        String instructions = capability.instructions(Manifest.create());
        assertNotNull(instructions);
        assertTrue(instructions.contains("shell body"));
        assertEquals(1, session.execCalls.size());
        ExecCommandArgs exec = session.execCalls.get(0);
        assertEquals(false, exec.login());
        assertEquals(10_000L, exec.yieldTimeMs());
        assertEquals(20_000, exec.maxOutputTokens());
        assertTrue(exec.cmd().startsWith("if [ -f 'memories/memory_summary.md' ]; then"));
    }

    @Test
    void shellReadWithoutMarkersYieldsNull() {
        MemorySession session = new MemorySession();
        session.readFileUnsupported = true;
        session.execOutput = "nothing here";
        MemoryCapability capability = (MemoryCapability) readCapability().bind(session);
        assertNull(capability.instructions(Manifest.create()));
    }

    @Test
    void hydrateFromStoreCopiesFilesIntoTheWorkspace() {
        MemoryStore.InMemory store = new MemoryStore.InMemory();
        store.writeText("memories/memory_summary.md", "hydrated");
        store.writeText("other/skip.md", "ignored");
        MaterializingSession session = new MaterializingSession();
        MemoryCapability capability = (MemoryCapability) new MemoryCapability(
            MemoryArgs.readOnly().withStore(store)).bind(session);

        String instructions = capability.instructions(Manifest.create());
        assertNotNull(instructions);
        assertTrue(instructions.contains("hydrated"));
        assertTrue(session.materialized.containsKey("memories/memory_summary.md"));
        assertFalse(session.materialized.containsKey("other/skip.md"));
    }

    @Test
    void generateConfigDefaultsAndValidation() {
        SandboxMemoryGenerateConfig defaults = MemoryCapability.normalizeGenerateConfig(Boolean.TRUE);
        assertEquals("gpt-5.4-mini", defaults.phaseOneModel());
        assertEquals("gpt-5.4", defaults.phaseTwoModel());
        assertEquals(256, defaults.consolidationLimit());
        assertEquals(500, defaults.phaseTwoTurns());

        SandboxMemoryGenerateConfig shared = MemoryCapability.normalizeGenerateConfig(Map.of(
            "model", "  custom-model  ",
            "maxRawMemoriesForConsolidation", 12,
            "phaseTwoMaxTurns", 7,
            "instructions", "be brief"));
        assertEquals("custom-model", shared.phaseOneModel());
        assertEquals("custom-model", shared.phaseTwoModel());
        assertEquals(12, shared.consolidationLimit());
        assertEquals(7, shared.phaseTwoTurns());
        assertEquals("be brief", shared.extraPrompt());

        UserError tooLarge = assertThrows(UserError.class, () -> MemoryCapability
            .normalizeGenerateConfig(Map.of("maxRawMemoriesForConsolidation", 0)));
        assertEquals("MemoryGenerateConfig.maxRawMemoriesForConsolidation must be an integer "
            + "between 1 and 4096.", tooLarge.getMessage());
    }

    @Test
    void snakeCaseKeysAreRejected() {
        UserError readError = assertThrows(UserError.class, () -> MemoryCapability
            .normalizeReadConfig(Map.of("live_update", true)));
        assertEquals("Use camelCase config keys in memory read config; snake_case key "
            + "\"live_update\" is not supported.", readError.getMessage());

        UserError generateError = assertThrows(UserError.class, () -> MemoryCapability
            .normalizeGenerateConfig(Map.of("extra_prompt", "x")));
        assertTrue(generateError.getMessage().contains("memory generate config"));
    }

    @Test
    void layoutValidation() {
        SandboxMemoryLayout defaults = MemoryCapability.normalizeLayoutConfig(null, null);
        assertEquals("memories", defaults.memoriesDir());
        assertEquals("sessions", defaults.sessionsDir());
        assertEquals("memory_summary.md", defaults.summaryFile());

        assertEquals("notes", MemoryCapability.normalizeLayoutConfig(null, "notes").memoriesDir());

        UserError escape = assertThrows(UserError.class, () -> MemoryCapability
            .normalizeLayoutConfig(null, "../outside"));
        assertEquals("layout.memoriesDir must be relative to the sandbox workspace root and must "
            + "not escape root, got: ../outside", escape.getMessage());

        UserError nestedSummary = assertThrows(UserError.class, () -> MemoryCapability
            .normalizeLayoutConfig(SandboxMemoryLayout.of("m", "s", "nested/summary.md"), null));
        assertEquals("Memory layout.summaryFile must be a file name.", nestedSummary.getMessage());

        UserError blank = assertThrows(UserError.class, () -> MemoryCapability
            .normalizeLayoutConfig(SandboxMemoryLayout.of("m", "", "s.md"), null));
        assertEquals("layout.sessionsDir must be non-empty.", blank.getMessage());
    }

    @Test
    void isMemoryCapabilityChecksTypeAndClass() {
        assertTrue(MemoryCapability.isMemoryCapability(readCapability()));
        assertFalse(MemoryCapability.isMemoryCapability(ShellCapability.shell()));
        assertFalse(MemoryCapability.isMemoryCapability(null));
    }

    @Test
    void readConfigTypedValuesAreNormalized() {
        assertNull(MemoryCapability.normalizeReadConfig(SandboxMemoryReadConfig.of(false, null)));
        SandboxMemoryReadConfig config = MemoryCapability.normalizeReadConfig(
            SandboxMemoryReadConfig.of(null, false));
        assertEquals(true, config.enabled());
        assertEquals(false, config.liveUpdate());
    }

    @Test
    void memoryFactoryMatchesReferenceHelper() {
        MemoryCapability capability = MemoryCapability.memory();
        assertTrue(capability.read().liveUpdate());
        assertSame(capability, capability.bind(new MemorySession()));
    }

    /** Small helper so set assertions read like the reference's {@code new Set([...])}. */
    private static final class SetHolder {
        static java.util.Set<String> of(String... values) {
            return java.util.Set.of(values);
        }
    }

    @Test
    void memoryAcceptsObjectLiteralFormWithLayoutMap() {
        MemoryCapability capability = MemoryCapability.memory(Map.of(
            "read", Map.of("liveUpdate", false),
            "layout", Map.of("directory", "notes", "sessionsDir", "runs",
                "summaryFile", "SUMMARY.md")));

        assertEquals("notes", capability.layout().memoriesDir());
        assertEquals("runs", capability.layout().sessionsDir());
        assertEquals("SUMMARY.md", capability.layout().summaryFile());
        assertEquals(false, capability.read().liveUpdateOrDefault(true));
        assertNull(capability.generate());
    }

    @Test
    void memoryRejectsSnakeCaseLayoutKeys() {
        UserError error = assertThrows(UserError.class, () -> MemoryCapability.memory(Map.of(
            "read", Boolean.TRUE,
            "layout", Map.of("memories_dir", "notes"))));
        assertTrue(error.getMessage().contains("memories_dir"));
    }

    @Test
    void memoryRejectsUnknownLayoutValue() {
        assertThrows(UserError.class, () -> MemoryCapability.memory(Map.of(
            "read", Boolean.TRUE,
            "layout", "notes")));
    }

    @Test
    void memoryRejectsNonStoreValue() {
        assertThrows(UserError.class, () -> MemoryCapability.memory(Map.of(
            "read", Boolean.TRUE,
            "store", "sqlite")));
    }
}
