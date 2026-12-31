package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.error.SandboxSkillsConfigError;
import io.agenticbox.sandbox.manifest.Manifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalDirSkillSourcesTest {

    @TempDir
    Path workspace;

    private void writeSkill(Path root, String directory, String markdown) throws IOException {
        Path skillDir = root.resolve(directory);
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"), markdown, StandardCharsets.UTF_8);
    }

    @Test
    void discoversChildDirectoriesWithSkillMarkdown() throws IOException {
        Path root = workspace.resolve("skills");
        Files.createDirectories(root);
        writeSkill(root, "beta", "# beta\njust a body\n");
        writeSkill(root, "alpha", """
            ---
            name: alpha-skill
            description: Alpha does the first thing.
            ---
            Body text.
            """);
        Files.createDirectories(root.resolve("gamma"));

        List<SkillIndexEntry> index = LocalDirSkillSources.discover(
            new LocalDirLazySkillSourceOptions(root.toString(), workspace.toString()), List.of());

        assertEquals(2, index.size());
        assertEquals("alpha-skill", index.get(0).name());
        assertEquals("Alpha does the first thing.", index.get(0).description());
        assertEquals("alpha", index.get(0).path());
        assertEquals("beta", index.get(1).name());
        assertEquals("No description provided.", index.get(1).description());
        assertEquals("beta", index.get(1).path());
    }

    @Test
    void sourceOutsideBaseDirectoryYieldsNoIndex() throws IOException {
        Path outside = Files.createTempDirectory("outside-skills");
        writeSkill(outside, "escape", "# escape\n");
        Path root = workspace.resolve("skills");
        Files.createDirectories(root);

        List<SkillIndexEntry> index = LocalDirSkillSources.discover(
            new LocalDirLazySkillSourceOptions(outside.toString(), root.toString()), List.of());

        assertTrue(index.isEmpty());
        Files.deleteIfExists(outside.resolve("escape").resolve("SKILL.md"));
        Files.deleteIfExists(outside.resolve("escape"));
        Files.deleteIfExists(outside);
    }

    @Test
    void lazySourceCarriesLocalDirEntryAndIndexCallback() throws IOException {
        Path root = workspace.resolve("skills");
        Files.createDirectories(root);
        writeSkill(root, "alpha", """
            ---
            description: Alpha skill
            ---
            """);

        LocalDirLazySkillSource source = LocalDirSkillSources.of(
            new LocalDirLazySkillSourceOptions(root.toString(), workspace.toString()));

        assertTrue(source.source() instanceof LocalDirEntry);
        assertEquals(root.toString(), ((LocalDirEntry) source.source()).src());
        assertNull(source.index());
        List<SkillIndexEntry> viaCallback = source.getIndex()
            .apply(Manifest.create(), SkillsCapability.DEFAULT_SKILLS_PATH);
        assertEquals(1, viaCallback.size());
        assertEquals("alpha", viaCallback.get(0).name());
        assertEquals("Alpha skill", viaCallback.get(0).description());
    }

    @Test
    void skillsArgsBuilderFeedsTheCapability() {
        SkillsArgs args = SkillsArgs.builder()
            .skills(List.of(SkillDescriptor.of("one", "First skill", "# one\n")))
            .skillsPath("skills")
            .build();

        SkillsCapability capability = SkillsCapability.skills(args);

        assertEquals("skills", capability.type());
        assertEquals("skills", capability.skillsPath());
        assertEquals(1, capability.skills().size());
        assertEquals("one", capability.skills().get(0).name());
    }

    @Test
    void skillsArgsEnforcesTheSameConfigurationRules() {
        assertThrows(SandboxSkillsConfigError.class,
            () -> SkillsCapability.skills(SkillsArgs.builder().build()));
        assertThrows(SandboxSkillsConfigError.class, () -> SkillsCapability.skills(
            SkillsArgs.builder()
                .skills(List.of(SkillDescriptor.of("a", "A", "# a\n")))
                .from(io.agenticbox.sandbox.entries.Entries.dir())
                .build()));
    }
}
