package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Agent;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.error.SandboxSkillsConfigError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SkillsCapabilityToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path workspace;

    /** Minimal session that can stage a local skill directory and remember what it wrote. */
    private static final class StagingSession implements SandboxSession, SandboxEntryMaterializer {
        private final Map<String, String> files = new LinkedHashMap<>();

        @Override
        public String backendId() {
            return "staging";
        }

        @Override
        public SandboxExecResult execCommand(io.agenticbox.sandbox.session.ExecCommandArgs args) {
            throw new UnsupportedOperationException("exec not used");
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            String content = files.get(path);
            if (content == null) {
                throw new io.agenticbox.sandbox.error.SandboxWorkspaceReadNotFoundError(
                    "missing: " + path, null);
            }
            return content.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public void writeFile(String path, byte[] content) {
            files.put(path, new String(content, StandardCharsets.UTF_8));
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
            throw new UnsupportedOperationException("snapshots not used");
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException("snapshots not used");
        }

        @Override
        public void close() {}

        @Override
        public void materializeEntry(String path, Entry entry) {
            LocalDirEntry localDir = (LocalDirEntry) entry;
            Path source = Path.of(localDir.src()).resolve("SKILL.md");
            try {
                files.put(path + "/SKILL.md",
                    Files.readString(source, StandardCharsets.UTF_8));
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
        }
    }

    private Path writeSkill(String name, String markdown) throws IOException {
        Path root = workspace.resolve("skills");
        Path skillDir = root.resolve(name);
        Files.createDirectories(skillDir);
        Files.writeString(skillDir.resolve("SKILL.md"), markdown, StandardCharsets.UTF_8);
        return root;
    }

    private static List<String> toolNames(List<Object> tools) {
        List<String> names = new ArrayList<>();
        for (Object tool : tools) {
            names.add(((Agent.Tool) tool).spec().name());
        }
        return names;
    }

    @Test
    void lazySourceContributesLoadSkillAndStagesItOnce() throws Exception {
        Path root = writeSkill("alpha", """
            ---
            name: alpha-skill
            description: Alpha does the first thing.
            ---
            Body.
            """);
        SkillsCapability capability = SkillsCapability.lazyFrom(LocalDirSkillSources.of(
            new LocalDirLazySkillSourceOptions(root.toString(), workspace.toString())));
        StagingSession session = new StagingSession();
        capability.bind(session);
        Manifest manifest = capability.processManifest(Manifest.create());

        assertEquals(List.of("load_skill"), toolNames(capability.tools()));

        Agent.Tool tool = (Agent.Tool) capability.tools().get(0);
        JsonNode first = tool.handler().run(null,
            JSON.valueToTree(Map.of("skill_name", "alpha-skill")));
        assertEquals("loaded", first.path("status").asText());
        assertEquals("alpha-skill", first.path("skill_name").asText());
        assertEquals(".agents/alpha", first.path("path").asText());
        assertTrue(session.files.containsKey(".agents/alpha/SKILL.md"));

        JsonNode second = tool.handler().run(null,
            JSON.valueToTree(Map.of("skill_name", "alpha-skill")));
        assertEquals("already_loaded", second.path("status").asText());
        assertEquals(".agents/alpha", second.path("path").asText());
        assertEquals(1, session.files.size());
        assertEquals(manifest.root(), capability.processManifest(manifest).root());
    }

    @Test
    void eagerSkillsContributeNoTools() throws IOException {
        writeSkill("alpha", "# alpha\n");
        SkillsCapability capability = SkillsCapability.of(
            List.of(SkillDescriptor.of("alpha", "Alpha", "# alpha\n")));

        assertTrue(capability.tools().isEmpty());
        assertThrows(SandboxSkillsConfigError.class, capability::loadSkillTool);
    }

    @Test
    void sessionWithoutMaterializerIsRejectedAtAssemblyTime() throws IOException {
        Path root = writeSkill("alpha", "# alpha\n");
        SkillsCapability capability = SkillsCapability.lazyFrom(LocalDirSkillSources.of(
            new LocalDirLazySkillSourceOptions(root.toString(), workspace.toString())));

        SandboxSession plainSession = new SandboxSession() {
            @Override
            public String backendId() {
                return "plain";
            }

            @Override
            public SandboxExecResult execCommand(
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
            public List<SandboxDirectoryEntry> listDirectory(String path) {
                return List.of();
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
            public void close() {}
        };
        capability.bind(plainSession);

        SandboxSkillsConfigError error =
            assertThrows(SandboxSkillsConfigError.class, capability::tools);
        assertTrue(error.getMessage().contains("pathExists() and materializeEntry()"));
    }
}
