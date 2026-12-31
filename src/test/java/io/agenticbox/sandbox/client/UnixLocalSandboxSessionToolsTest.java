package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.ViewImageArgs;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import io.agenticbox.tools.hosted.ApplyPatchResult;
import io.agenticbox.tools.hosted.Editor;
import io.agenticbox.types.protocol.ToolOutputImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Session-level editor and view-image hooks of the unix-local sandbox. */
class UnixLocalSandboxSessionToolsTest {

    private static final byte[] PNG = {
            (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x01};

    private static UnixLocalSandboxClient.CreatedSession create(Path base, Manifest manifest) {
        return new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder().workspaceBaseDir(base).build())
                .createWithState(SandboxClientCreateArgs.of(manifest));
    }

    @Test
    void viewImageSniffsTheMediaType(@TempDir Path base) {
        UnixLocalSandboxClient.CreatedSession created = create(base, Manifest.builder()
                .root("/workspace").build());
        SandboxSession session = created.session();
        try {
            session.writeFile("/workspace/pictures/a.png", PNG);
            ToolOutputImage image = session.viewImage(ViewImageArgs.of("/workspace/pictures/a.png"));
            assertNotNull(image);
            assertEquals("image/png", image.mediaType());
            assertArrayEquals(PNG, image.data());
        } finally {
            session.close();
        }
    }

    @Test
    void viewImageMapsFailuresToTheReferenceMessages(@TempDir Path base) {
        UnixLocalSandboxClient.CreatedSession created = create(base, Manifest.builder()
                .root("/workspace").build());
        SandboxSession session = created.session();
        try {
            UserError missing = assertThrows(UserError.class,
                    () -> session.viewImage(ViewImageArgs.of("/workspace/missing.png")));
            assertEquals("Image file not found: /workspace/missing.png", missing.getMessage());

            Files.createDirectories(created.state().workspaceRootPath().resolve("dir"));
            UserError notFile = assertThrows(UserError.class,
                    () -> session.viewImage(ViewImageArgs.of("/workspace/dir")));
            assertEquals("Image path is not a file: /workspace/dir", notFile.getMessage());
        } catch (IOException ex) {
            throw new AssertionError(ex);
        } finally {
            session.close();
        }
    }

    @Test
    void createEditorMapsSandboxPathsOntoTheWorkspace(@TempDir Path base) {
        UnixLocalSandboxClient.CreatedSession created = create(base, Manifest.builder()
                .root("/workspace").build());
        SandboxSession session = created.session();
        try {
            Editor editor = session.createEditor(null);
            assertNotNull(editor);
            ApplyPatchResult result = editor.createFile(
                    new ApplyPatchOperation.CreateFile("/workspace/notes/a.txt", "+hello\n"), null);
            assertEquals(ApplyPatchResult.Status.COMPLETED, result.status());
            assertTrue(Files.readString(
                    created.state().workspaceRootPath().resolve("notes/a.txt"))
                    .startsWith("hello"));
        } catch (IOException ex) {
            throw new AssertionError(ex);
        } finally {
            session.close();
        }
    }

    @Test
    void createEditorRefusesEscapingPaths(@TempDir Path base) {
        UnixLocalSandboxClient.CreatedSession created = create(base, Manifest.builder()
                .root("/workspace").build());
        SandboxSession session = created.session();
        try {
            Editor editor = session.createEditor(null);
            UserError error = assertThrows(UserError.class, () -> editor.createFile(
                    new ApplyPatchOperation.CreateFile("/etc/passwd", "+x\n"), null));
            // The path policy rejects the escape before an editor ever sees it.
            assertTrue(error.getMessage().contains("escapes the workspace root")
                            || error.getMessage().contains("outside the workspace root"),
                    error.getMessage());
        } finally {
            session.close();
        }
    }

    @Test
    void writeFileKeepsUtf8ContentReadableBack(@TempDir Path base) {
        UnixLocalSandboxClient.CreatedSession created = create(base, Manifest.builder()
                .root("/workspace").build());
        SandboxSession session = created.session();
        try {
            session.writeFile("/workspace/note.txt", "héllo".getBytes(StandardCharsets.UTF_8));
            assertEquals("héllo", new String(
                    session.readFile("/workspace/note.txt", 0), StandardCharsets.UTF_8));
        } finally {
            session.close();
        }
    }
}

