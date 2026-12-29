package io.agenticbox.tools.hosted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalEditorTest {
    @TempDir
    Path baseDir;

    private LocalEditor editor() {
        return new LocalEditor(baseDir);
    }

    private String read(Path path) throws Exception {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    @Test
    void createFileWritesContent() throws Exception {
        ApplyPatchResult result = editor().createFile(
                new ApplyPatchOperation.CreateFile("note.txt", "+hello\n+world\n"), null);
        assertEquals(ApplyPatchResult.Status.COMPLETED, result.status());
        assertEquals("hello\nworld", read(baseDir.resolve("note.txt")));
    }

    @Test
    void createExistingFileFails() throws Exception {
        Files.writeString(baseDir.resolve("note.txt"), "existing");
        ApplyPatchResult result = editor().createFile(
                new ApplyPatchOperation.CreateFile("note.txt", "+new\n"), null);
        assertEquals(ApplyPatchResult.Status.FAILED, result.status());
        assertEquals("existing", read(baseDir.resolve("note.txt")));
    }

    @Test
    void updateFileAppliesDiff() throws Exception {
        Files.writeString(baseDir.resolve("a.txt"), "hello\nworld\n");
        ApplyPatchResult result = editor().updateFile(
                new ApplyPatchOperation.UpdateFile("a.txt", " hello\n-world\n+earth\n"), null);
        assertEquals(ApplyPatchResult.Status.COMPLETED, result.status());
        assertEquals("hello\nearth\n", read(baseDir.resolve("a.txt")));
    }

    @Test
    void updateMissingFileFails() {
        ApplyPatchResult result = editor().updateFile(
                new ApplyPatchOperation.UpdateFile("missing.txt", "-x\n+y\n"), null);
        assertEquals(ApplyPatchResult.Status.FAILED, result.status());
    }

    @Test
    void updateFileMoves() throws Exception {
        Files.writeString(baseDir.resolve("a.txt"), "hello\n");
        ApplyPatchResult result = editor().updateFile(
                new ApplyPatchOperation.UpdateFile("a.txt", " hello\n+new\n", "b.txt"), null);
        assertEquals(ApplyPatchResult.Status.COMPLETED, result.status());
        assertFalse(Files.exists(baseDir.resolve("a.txt")));
        assertTrue(Files.exists(baseDir.resolve("b.txt")));
        assertEquals("hello\nnew\n", read(baseDir.resolve("b.txt")));
    }

    @Test
    void deleteFileRemoves() throws Exception {
        Files.writeString(baseDir.resolve("a.txt"), "content");
        ApplyPatchResult result = editor().deleteFile(new ApplyPatchOperation.DeleteFile("a.txt"), null);
        assertEquals(ApplyPatchResult.Status.COMPLETED, result.status());
        assertFalse(Files.exists(baseDir.resolve("a.txt")));
    }

    @Test
    void deleteMissingFileFails() {
        ApplyPatchResult result = editor().deleteFile(new ApplyPatchOperation.DeleteFile("missing.txt"), null);
        assertEquals(ApplyPatchResult.Status.FAILED, result.status());
    }

    @Test
    void rejectsPathTraversal() {
        assertThrows(IllegalArgumentException.class, () -> editor().createFile(
                new ApplyPatchOperation.CreateFile("../escape.txt", "+x\n"), null));
        assertThrows(IllegalArgumentException.class, () -> editor().updateFile(
                new ApplyPatchOperation.UpdateFile("../../escape.txt", "-x\n+y\n"), null));
        assertThrows(IllegalArgumentException.class, () -> editor().deleteFile(
                new ApplyPatchOperation.DeleteFile("../escape.txt"), null));
    }

    @Test
    void rejectsMoveToTraversal() throws Exception {
        Files.writeString(baseDir.resolve("a.txt"), "hello\n");
        assertThrows(IllegalArgumentException.class, () -> editor().updateFile(
                new ApplyPatchOperation.UpdateFile("a.txt", " hello\n", "../escape.txt"), null));
    }
}
