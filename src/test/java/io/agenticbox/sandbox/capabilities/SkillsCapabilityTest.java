package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.error.SandboxSkillsConfigError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import io.agenticbox.sandbox.session.SandboxSession;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Skills capability: validation, materialization and index derivation. */
class SkillsCapabilityTest {

    private static Manifest emptyManifest() {
        return Manifest.builder().root("/workspace").build();
    }

    private static DirEntry dir(Map<String, Entry> children) {
        return new DirEntry(EntryCommon.empty(), children);
    }

    private static DirEntry dirWithDescription(String description, Map<String, Entry> children) {
        return new DirEntry(new EntryCommon(description, false, null,
            io.agenticbox.sandbox.permissions.Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS), children);
    }

    private static FileEntry file(String content) {
        return new FileEntry(EntryCommon.empty(), content);
    }

    @Test
    void requiresExactlyOneSource() {
        SandboxSkillsConfigError none = assertThrows(SandboxSkillsConfigError.class,
            () -> new SkillsCapability(null, null, null, null, null));
        assertTrue(none.getMessage().contains("requires `skills`, `from`, or `lazyFrom`"),
            none.getMessage());

        SandboxSkillsConfigError both = assertThrows(SandboxSkillsConfigError.class,
            () -> new SkillsCapability(
                List.of(SkillDescriptor.of("a", "d", "# a")),
                dir(Map.of()), null, null, null));
        assertTrue(both.getMessage().contains("accepts only one"), both.getMessage());
    }

    @Test
    void fromMustBeDirectoryLike() {
        SandboxSkillsConfigError error = assertThrows(SandboxSkillsConfigError.class,
            () -> SkillsCapability.fromEntry(file("not a directory")));

        assertTrue(error.getMessage().contains("directory-like"), error.getMessage());
    }

    @Test
    void duplicateSkillNamesAreRejected() {
        SandboxSkillsConfigError error = assertThrows(SandboxSkillsConfigError.class,
            () -> SkillsCapability.of(List.of(
                SkillDescriptor.of("dup", "a", "# a"),
                SkillDescriptor.of("./dup", "b", "# b"))));

        assertTrue(error.getMessage().contains("duplicate skill name: ./dup"), error.getMessage());
    }

    @Test
    void skillsPathDefaultsToDotAgents() {
        assertEquals(".agents", SkillsCapability.of(List.of(
            SkillDescriptor.of("a", "d", "# a"))).skillsPath());
        assertEquals("my-skills", new SkillsCapability(
            List.of(SkillDescriptor.of("a", "d", "# a")), null, null, null, "/my-skills/").skillsPath());
    }

    @Test
    void declaredSkillsAreMaterializedUnderSkillsPath() {
        SkillsCapability capability = SkillsCapability.of(List.of(
            SkillDescriptor.of("pdf", "Work with PDFs", "# PDF\nbody")));

        Manifest processed = capability.processManifest(emptyManifest());

        Entry materialized = processed.entries().get(".agents/pdf");
        assertNotNull(materialized, processed.entries().keySet().toString());
        DirEntry skillDir = (DirEntry) materialized;
        assertTrue(skillDir.children().get("SKILL.md") instanceof FileEntry);
        assertEquals("# PDF\nbody", ((FileEntry) skillDir.children().get("SKILL.md")).content());
    }

    @Test
    void declaredSkillScriptsReferencesAndAssetsAreNestedDirs() {
        SkillsCapability capability = new SkillsCapability(List.of(new SkillDescriptor(
            "pdf", "d", "# pdf", null, Map.of("run.sh", file("echo")),
            Map.of("api.md", file("ref")), Map.of("logo.png", file("png")), null, false)),
            null, null, null, null);

        DirEntry skillDir = (DirEntry) capability.processManifest(emptyManifest()).entries().get(".agents/pdf");

        assertTrue(skillDir.children().get("scripts") instanceof DirEntry);
        assertTrue(skillDir.children().get("references") instanceof DirEntry);
        assertTrue(skillDir.children().get("assets") instanceof DirEntry);
    }

    @Test
    void overlappingManifestEntriesAreRejectedForDeclaredSkills() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put(".agents/pdf", dir(Map.of()));
        Manifest manifest = Manifest.builder().root("/workspace").entries(entries).build();
        SkillsCapability capability = SkillsCapability.of(List.of(
            SkillDescriptor.of("pdf", "d", "# pdf")));

        SandboxSkillsConfigError error =
            assertThrows(SandboxSkillsConfigError.class, () -> capability.processManifest(manifest));
        assertTrue(error.getMessage().contains("skill path overlaps existing manifest entries: .agents/pdf"),
            error.getMessage());
    }

    @Test
    void overlappingEntriesAreRejectedForFrom() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put(".agents", dir(Map.of()));
        Manifest manifest = Manifest.builder().root("/workspace").entries(entries).build();

        SandboxSkillsConfigError error = assertThrows(SandboxSkillsConfigError.class,
            () -> SkillsCapability.fromEntry(dir(Map.of())).processManifest(manifest));
        assertTrue(error.getMessage().contains("skills path overlaps existing manifest entries: .agents"),
            error.getMessage());
    }

    @Test
    void lazySourcesRefuseToOverlapButLeaveTheManifestAlone() {
        Manifest manifest = Manifest.builder().root("/workspace")
            .entries(Map.of(".agents/pdf", dir(Map.of()))).build();
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of())));

        SandboxSkillsConfigError error =
            assertThrows(SandboxSkillsConfigError.class, () -> capability.processManifest(manifest));
        assertTrue(error.getMessage().contains("skills lazyFrom path overlaps"), error.getMessage());
        assertEquals(1, manifest.entries().size(),
            "a refused lazy manifest must not be mutated in place");
    }

    @Test
    void fromEntryIsInstalledAtSkillsPath() {
        DirEntry source = dir(Map.of("pdf", dir(Map.of("SKILL.md", file("# pdf")))));
        Manifest processed = SkillsCapability.fromEntry(source).processManifest(emptyManifest());

        assertSame(source, processed.entries().get(".agents"));
    }

    @Test
    void eagerIndexNeedsADeclaredSkillFile() {
        DirEntry root = dir(Map.of(
            "with-skill", dirWithDescription("has one", Map.of("SKILL.md", file("# x"))),
            "no-skill", dirWithDescription("has none", Map.of("README.md", file("x")))));

        List<SkillIndexEntry> index = SkillsCapability.deriveIndexFromDirEntry(root, "eager");

        assertEquals(1, index.size());
        assertEquals("with-skill", index.get(0).name());
        assertEquals("has one", index.get(0).description());
    }

    @Test
    void eagerIndexAlsoAcceptsASkillFileBesideTheDirectory() {
        DirEntry root = dir(Map.of(
            "with-skill", dir(Map.of()),
            "with-skill/SKILL.md", file("# x")));

        List<SkillIndexEntry> index = SkillsCapability.deriveIndexFromDirEntry(root, "eager");

        assertEquals(1, index.size());
        assertEquals("with-skill", index.get(0).name());
        assertEquals(SkillsCapability.NO_DESCRIPTION, index.get(0).description());
    }

    @Test
    void lazyIndexCountsEveryChildDirectory() {
        DirEntry root = dir(Map.of(
            "alpha", dir(Map.of()),
            "beta", dir(Map.of()),
            "notes.md", file("not a dir")));

        List<SkillIndexEntry> index = SkillsCapability.deriveIndexFromDirEntry(root, "lazy");

        assertEquals(List.of("alpha", "beta"),
            index.stream().map(SkillIndexEntry::name).sorted().toList());
    }

    @Test
    void instructionsListDeclaredSkillsWithResolvedPaths() {
        SkillsCapability capability = SkillsCapability.of(List.of(
            SkillDescriptor.of("pdf", "Work with PDFs", "# pdf"),
            SkillDescriptor.of("audio", "Work with audio", "# audio")));
        capability.bindWorkspaceScope(io.agenticbox.sandbox.workspace.SandboxWorkspaceScope.unanchored());

        String instructions = capability.instructions(emptyManifest());

        assertNotNull(instructions);
        assertTrue(instructions.contains("## Skills"), instructions);
        assertTrue(instructions.contains("- audio: Work with audio (file: .agents/audio)"), instructions);
        assertTrue(instructions.contains("- pdf: Work with PDFs (file: .agents/pdf)"), instructions);
        assertTrue(instructions.contains("### How to use skills"), instructions);
        assertFalse(instructions.contains("### Lazy loading"), instructions);
    }

    @Test
    void lazyInstructionsIncludeTheLazyLoadingSection() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of()), List.of(new SkillIndexEntry("pdf", "PDFs"))));

        String instructions = capability.instructions(emptyManifest());

        assertNotNull(instructions);
        assertTrue(instructions.contains("### Lazy loading"), instructions);
        assertTrue(instructions.contains("call `load_skill`"), instructions);
        assertTrue(instructions.contains("- pdf: PDFs (file: .agents/pdf)"), instructions);
    }

    @Test
    void instructionsAreNullWithoutAnySkills() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of())));

        assertEquals(null, capability.instructions(emptyManifest()));
    }

    @Test
    void fromWithoutAClaimedIndexFallsBackToDiscoveryInstructions() {
        DirEntry source = dir(Map.of("pdf", dir(Map.of())));
        SkillsCapability capability = SkillsCapability.fromEntry(source);

        String instructions = capability.instructions(emptyManifest());

        assertNotNull(instructions);
        assertTrue(instructions.contains("### Skill source"), instructions);
        assertTrue(instructions.contains("Skills are materialized under .agents"), instructions);
    }

    @Test
    void lazyMatchAcceptsNamePathAndBaseName() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of()), List.of(
                new SkillIndexEntry("pdf", "PDFs", "group/pdf"))));

        assertEquals("pdf", capability.resolveLazySkillMatch("pdf", emptyManifest()).name());
        assertEquals("pdf", capability.resolveLazySkillMatch("group/pdf", emptyManifest()).name());
        assertEquals("pdf", capability.resolveLazySkillMatch("pdf", emptyManifest()).name());
    }

    @Test
    void lazyMatchRejectsUnknownNames() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of()), List.of(new SkillIndexEntry("pdf", "PDFs"))));

        SandboxSkillsConfigError error = assertThrows(SandboxSkillsConfigError.class,
            () -> capability.resolveLazySkillMatch("nope", emptyManifest()));
        assertTrue(error.getMessage().contains("lazy skill not found: nope"), error.getMessage());
    }

    @Test
    void lazyMatchRejectsAmbiguousNames() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of()), List.of(
                new SkillIndexEntry("a", "A", "one/shared"),
                new SkillIndexEntry("b", "B", "two/shared"))));

        SandboxSkillsConfigError error = assertThrows(SandboxSkillsConfigError.class,
            () -> capability.resolveLazySkillMatch("shared", emptyManifest()));
        assertTrue(error.getMessage().contains("lazy skill name is ambiguous: shared"),
            error.getMessage());
    }

    /** Session stub that records the staged path; {@code existing} drives the readiness probe. */
    private static final class StagingSession implements SandboxSession, SandboxEntryMaterializer {
        private final java.util.List<String> staged = new java.util.ArrayList<>();
        private boolean ready;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public io.agenticbox.sandbox.session.SandboxExecResult execCommand(
                io.agenticbox.sandbox.session.ExecCommandArgs args) {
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
        public List<io.agenticbox.sandbox.session.SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String path) {
            return ready && path.endsWith("SKILL.md");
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
        public void materializeEntry(String path, Entry entry) {
            staged.add(path);
        }

        @Override
        public void close() {
        }
    }

    @Test
    void stagingCopiesTheSkillOnceAndReportsLoaded() {
        DirEntry source = dir(Map.of("pdf", dir(Map.of("SKILL.md", file("# pdf")))));
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(source, List.of(new SkillIndexEntry("pdf", "PDFs"))));
        StagingSession session = new StagingSession();

        SkillsCapability.StageResult result =
            capability.stageLazySkill("pdf", emptyManifest(), session);

        assertEquals("loaded", result.status());
        assertEquals("pdf", result.skillName());
        assertEquals(".agents/pdf", result.path());
        assertEquals(List.of(".agents/pdf"), session.staged);
    }

    @Test
    void stagingReportsAlreadyLoadedWhenTheMarkdownIsPresent() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of()), List.of(new SkillIndexEntry("pdf", "PDFs"))));
        StagingSession session = new StagingSession();
        session.ready = true;

        SkillsCapability.StageResult result =
            capability.stageLazySkill("pdf", emptyManifest(), session);

        assertEquals("already_loaded", result.status());
        assertTrue(session.staged.isEmpty(), "an already staged skill must not be copied again");
    }

    @Test
    void stagingRequiresAMaterializingSession() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of()), List.of(new SkillIndexEntry("pdf", "PDFs"))));

        // A proxy only implements SandboxSession, so the materializer SPI is absent.
        SandboxSession plain = (SandboxSession) java.lang.reflect.Proxy.newProxyInstance(
            SandboxSession.class.getClassLoader(), new Class<?>[]{SandboxSession.class},
            (proxy, method, methodArgs) -> null);

        assertThrows(io.agenticbox.sandbox.error.SandboxSkillsConfigError.class,
            () -> capability.stageLazySkill("pdf", emptyManifest(), plain));
    }

    @Test
    void localDirSourcesGetTheSkillPathAppended() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(io.agenticbox.sandbox.entries.LocalDirEntry.of("/host/skills")));

        Entry rewritten = capability.resolveLazySkillEntry(
            io.agenticbox.sandbox.entries.LocalDirEntry.of("/host/skills/"), "group/pdf");

        assertEquals("/host/skills/group/pdf",
            ((io.agenticbox.sandbox.entries.LocalDirEntry) rewritten).src());
    }

    @Test
    void gitRepoSourcesGetTheSkillPathAppendedToTheirSubpath() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of())));
        io.agenticbox.sandbox.entries.GitRepoEntry repo = new io.agenticbox.sandbox.entries.GitRepoEntry(
            EntryCommon.empty(), "github.com", "org/skills", "main", "bundled");

        Entry rewritten = capability.resolveLazySkillEntry(repo, "pdf");

        assertEquals("bundled/pdf",
            ((io.agenticbox.sandbox.entries.GitRepoEntry) rewritten).subpath());
    }

    @Test
    void dirSourcesAreWalkedToTheChildAndMissingPathsAreRejected() {
        DirEntry source = dir(Map.of("group", dir(Map.of("pdf", dir(Map.of())))));
        SkillsCapability capability = SkillsCapability.lazyFrom(LocalDirLazySkillSource.of(source));

        assertTrue(capability.resolveLazySkillEntry(source, "group/pdf") instanceof DirEntry);
        assertThrows(io.agenticbox.sandbox.error.SandboxSkillsConfigError.class,
            () -> capability.resolveLazySkillEntry(source, "group/nope"));
    }

    @Test
    void loadSkillToolIsOnlyDeclaredForLazySources() {
        SkillsCapability eager = SkillsCapability.of(List.of(SkillDescriptor.of("pdf", "d", "# pdf")));

        assertThrows(io.agenticbox.sandbox.error.SandboxSkillsConfigError.class,
            () -> eager.loadSkillTool(emptyManifest()));
    }

    @Test
    void loadSkillToolRequiresABoundSession() {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of()), List.of(new SkillIndexEntry("pdf", "PDFs"))));

        assertThrows(io.agenticbox.sandbox.error.SandboxConfigurationError.class,
            () -> capability.loadSkillTool(emptyManifest()));
    }

    @Test
    void loadSkillToolStagesTheSkillAndReportsItsPath() throws Exception {
        DirEntry source = dir(Map.of("pdf", dir(Map.of("SKILL.md", file("# pdf")))));
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(source, List.of(new SkillIndexEntry("pdf", "PDFs"))));
        StagingSession session = new StagingSession();
        capability.bind(session);

        io.agenticbox.Agent.Tool tool = capability.loadSkillTool(emptyManifest());

        assertEquals("load_skill", tool.spec().name());
        assertEquals("object", tool.spec().inputSchema().path("type").asText());
        assertTrue(tool.spec().inputSchema().path("properties").has("skill_name"));
        assertEquals("skill_name",
            tool.spec().inputSchema().path("required").get(0).asText());

        com.fasterxml.jackson.databind.JsonNode result = tool.handler().run(
            new io.agenticbox.Agent.Context("run", "agent", "call", null),
            io.agenticbox.Agent.json(Map.of("skill_name", "pdf")));

        assertEquals("loaded", result.path("status").asText());
        assertEquals("pdf", result.path("skill_name").asText());
        assertEquals(".agents/pdf", result.path("path").asText());
        assertEquals(List.of(".agents/pdf"), session.staged);
    }

    @Test
    void loadSkillToolRejectsAnEmptyName() throws Exception {
        SkillsCapability capability = SkillsCapability.lazyFrom(
            LocalDirLazySkillSource.of(dir(Map.of()), List.of(new SkillIndexEntry("pdf", "PDFs"))));
        capability.bind(new StagingSession());

        io.agenticbox.Agent.Tool tool = capability.loadSkillTool(emptyManifest());

        assertThrows(io.agenticbox.sandbox.error.SandboxSkillsConfigError.class,
            () -> tool.handler().run(new io.agenticbox.Agent.Context("run", "agent", "call", null),
                io.agenticbox.Agent.json(Map.of())));
    }

    /** Session stub backed by an in-memory listing and file map. */
    private static final class WorkspaceSession implements SandboxSession {
        private final java.util.Map<String, List<io.agenticbox.sandbox.session.SandboxDirectoryEntry>> listings;
        private final java.util.Map<String, String> files;

        private WorkspaceSession(
                java.util.Map<String, List<io.agenticbox.sandbox.session.SandboxDirectoryEntry>> listings,
                java.util.Map<String, String> files) {
            this.listings = listings;
            this.files = files;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public io.agenticbox.sandbox.session.SandboxExecResult execCommand(
                io.agenticbox.sandbox.session.ExecCommandArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            String content = files.get(path);
            if (content == null) {
                throw new IllegalStateException("No such file: " + path);
            }
            return content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }

        @Override
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<io.agenticbox.sandbox.session.SandboxDirectoryEntry> listDirectory(String path) {
            List<io.agenticbox.sandbox.session.SandboxDirectoryEntry> entries = listings.get(path);
            if (entries == null) {
                throw new IllegalStateException("No such file or directory: " + path);
            }
            return entries;
        }

        @Override
        public boolean exists(String path) {
            return files.containsKey(path) || listings.containsKey(path);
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

    private static io.agenticbox.sandbox.session.SandboxDirectoryEntry dirEntry(String name) {
        return new io.agenticbox.sandbox.session.SandboxDirectoryEntry(
            name, ".agents/" + name, io.agenticbox.sandbox.session.SandboxDirectoryEntry.Type.DIR
                .wireValue());
    }

    @Test
    void runtimeMetadataReadsFrontmatterFromEachSkillDirectory() {
        DirEntry source = dir(Map.of(
            "pdf", dirWithDescription("declared pdf", Map.of("SKILL.md", file("# pdf"))),
            "empty", dir(Map.of())));
        SkillsCapability capability = SkillsCapability.fromEntry(source);
        capability.bind(new WorkspaceSession(
            Map.of(".agents", List.of(dirEntry("pdf"), dirEntry("empty"))),
            Map.of(".agents/pdf/SKILL.md",
                "---\nname: pdf-tools\ndescription: Work with PDFs\n---\nbody")));

        String instructions = capability.instructions(emptyManifest());

        assertNotNull(instructions);
        assertTrue(instructions.contains("- pdf-tools: Work with PDFs (file: .agents/pdf)"),
            instructions);
        assertFalse(instructions.contains("empty"), "a directory without SKILL.md is skipped");
    }

    @Test
    void aMissingSkillsPathStillRendersDiscoveryInstructions() {
        SkillsCapability capability = SkillsCapability.fromEntry(dir(Map.of("pdf", dir(Map.of()))));
        capability.bind(new WorkspaceSession(Map.of(), Map.of()));

        String instructions = capability.instructions(emptyManifest());

        assertNotNull(instructions);
        assertTrue(instructions.contains("### Skill source"), instructions);
    }

    @Test
    void unreadableMetadataFallsBackToDeclaredSkillsThatExist() {
        DirEntry source = dir(Map.of(
            "pdf", dir(Map.of()),
            "nested/audio", dir(Map.of("SKILL.md", file("# audio")))));
        SkillsCapability capability = SkillsCapability.fromEntry(source);
        // The listing knows both direct children, but only the nested declaration can be confirmed
        // beyond the shallow listing, so it is the one that survives.
        capability.bind(new WorkspaceSession(
            Map.of(".agents", List.of(dirEntry("pdf"), dirEntry("nested"))),
            Map.of(".agents/nested/audio/SKILL.md", "# audio")));

        String instructions = capability.instructions(emptyManifest());

        assertNotNull(instructions);
        assertTrue(instructions.contains("audio"), instructions);
    }

    @Test
    void aConfiguredIndexWinsAndSuppressesDeclaredFallback() {
        DirEntry source = dir(Map.of("pdf", dir(Map.of())));
        SkillsCapability capability = new SkillsCapability(null, source, null,
            List.of(new SkillIndexEntry("backend", "Backend only", "backend")), null);
        capability.bind(new WorkspaceSession(Map.of(".agents", List.of(dirEntry("pdf"))), Map.of()));

        String instructions = capability.instructions(emptyManifest());

        assertNotNull(instructions);
        assertTrue(instructions.contains("- backend: Backend only (file: .agents/backend)"),
            instructions);
        assertFalse(instructions.contains("pdf"), instructions);
    }

    @Test
    void capabilityTypeIsSkills() {
        assertEquals("skills", SkillsCapability.of(List.of(
            SkillDescriptor.of("a", "d", "# a"))).type());
    }
}
