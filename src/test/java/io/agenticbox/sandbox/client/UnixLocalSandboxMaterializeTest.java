package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.Entries;
import io.agenticbox.sandbox.error.SandboxInvalidManifestPathError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies that the unix-local session can stage manifest entries, as the reference does. */
class UnixLocalSandboxMaterializeTest {

    @TempDir
    Path tempDir;

    private UnixLocalSandbox sandbox() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        return UnixLocalSandbox.builder(tempDir, manifest).build();
    }

    @Test
    void sessionIsAnEntryMaterializer() {
        UnixLocalSandbox sandbox = sandbox();
        assertTrue(sandbox instanceof SandboxEntryMaterializer);
        sandbox.close();
    }

    @Test
    void stagesInlineFileEntry() throws Exception {
        UnixLocalSandbox sandbox = sandbox();
        sandbox.materializeEntry("notes/hello.txt", Entries.file("hello"));

        Path staged = tempDir.resolve("notes/hello.txt");
        assertTrue(Files.isRegularFile(staged));
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(staged));
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8),
                sandbox.readFile("notes/hello.txt", 0));
        sandbox.close();
    }

    @Test
    void stagesLocalDirectoryEntry() throws Exception {
        Path source = Files.createDirectories(tempDir.resolve("sources/alpha"));
        Files.writeString(source.resolve("SKILL.md"), "---\nname: alpha\n---\nbody\n");
        UnixLocalSandbox sandbox = sandbox();

        sandbox.materializeEntry(".agents/alpha", Entries.localDir("sources/alpha"));

        assertEquals("---\nname: alpha\n---\nbody\n",
                Files.readString(tempDir.resolve(".agents/alpha/SKILL.md")));
        sandbox.close();
    }

    @Test
    void rejectsDestinationOutsideWorkspace() {
        UnixLocalSandbox sandbox = sandbox();
        assertThrows(SandboxInvalidManifestPathError.class,
                () -> sandbox.materializeEntry("/etc/escape.txt", Entries.file("x")));
        sandbox.close();
    }

    @Test
    void rejectsAfterClose() {
        UnixLocalSandbox sandbox = sandbox();
        sandbox.close();
        assertThrows(RuntimeException.class,
                () -> sandbox.materializeEntry("a.txt", Entries.file("x")));
    }
}
