package io.agenticbox.sandbox.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.error.SandboxArchiveError;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceArchiveTest {

    @TempDir
    Path tempDir;

    @Test
    void roundTripsArchive() throws IOException {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source.resolve("sub"));
        Files.writeString(source.resolve("a.txt"), "hello");
        Files.writeString(source.resolve("sub/b.txt"), "world");

        byte[] archive = WorkspaceArchive.create(source, java.util.Set.of());

        Path destination = tempDir.resolve("destination");
        WorkspaceArchive.restore(archive, destination, null);

        assertEquals("hello", Files.readString(destination.resolve("a.txt")));
        assertEquals("world", Files.readString(destination.resolve("sub/b.txt")));
    }

    @Test
    void rejectsParentTraversal() throws IOException {
        Path destination = tempDir.resolve("dest");
        Files.createDirectories(destination);
        String malicious = "{\"version\":1,\"directories\":[],\"files\":[{\"path\":\"../escape.txt\",\"data\":\"aGk=\"}]}";

        assertThrows(UserError.class, () -> WorkspaceArchive.restore(
                malicious.getBytes(StandardCharsets.UTF_8), destination, null));
    }

    @Test
    void rejectsAbsolutePath() throws IOException {
        Path destination = tempDir.resolve("dest");
        Files.createDirectories(destination);
        String malicious = "{\"version\":1,\"directories\":[],\"files\":[{\"path\":\"/etc/passwd\",\"data\":\"aGk=\"}]}";

        assertThrows(UserError.class, () -> WorkspaceArchive.restore(
                malicious.getBytes(StandardCharsets.UTF_8), destination, null));
    }

    @Test
    void enforcesMemberCountLimit() throws IOException {
        Path destination = tempDir.resolve("dest");
        Files.createDirectories(destination);
        String archive = "{\"version\":1,\"directories\":[],\"files\":["
                + "{\"path\":\"a.txt\",\"data\":\"aGk=\"},{\"path\":\"b.txt\",\"data\":\"aGk=\"}]}";
        ResolvedSandboxArchiveLimits limits = new ResolvedSandboxArchiveLimits(1024, 1024, 1);

        assertThrows(SandboxArchiveError.class, () -> WorkspaceArchive.restore(
                archive.getBytes(StandardCharsets.UTF_8), destination, limits));
    }

    @Test
    void enforcesInputSizeLimit() throws IOException {
        Path destination = tempDir.resolve("dest");
        Files.createDirectories(destination);
        String archive = "{\"version\":1,\"directories\":[],\"files\":[{\"path\":\"a.txt\",\"data\":\"aGk=\"}]}";
        ResolvedSandboxArchiveLimits limits = new ResolvedSandboxArchiveLimits(1, 1024, 100);

        assertThrows(SandboxArchiveError.class, () -> WorkspaceArchive.restore(
                archive.getBytes(StandardCharsets.UTF_8), destination, limits));
    }
}
