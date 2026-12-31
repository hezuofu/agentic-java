package io.agenticbox.sandbox.docker;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Live Docker coverage. Skipped (reported as skipped, never as passed) when the daemon or the test
 * image is unavailable, matching the plan's "no fake verification" rule.
 */
class DockerSandboxSessionTest {

    private static final String IMAGE = "alpine:3.20";

    private static boolean daemonAndImageAvailable() {
        var info = DockerCli.run(List.of("info", "--format", "{{.ServerVersion}}"), null, 20_000);
        if (!info.succeeded()) return false;
        var images = DockerCli.run(List.of("images", "--format", "{{.Repository}}:{{.Tag}}"), null, 20_000);
        if (!images.succeeded()) return false;
        return new String(images.stdout(), StandardCharsets.UTF_8).contains(IMAGE);
    }

    @Test
    void execReadWriteListAndExists() {
        Assumptions.assumeTrue(daemonAndImageAvailable(),
                "docker daemon or " + IMAGE + " not available; integration test not run");
        try (var client = new DockerSandboxClient(
                DockerSandboxClientOptions.builder().image(IMAGE).build()).start()) {
            var session = client.createSession();
            assertEquals("docker", session.backendId());
            assertFalse(session.supportsPty());

            var echo = session.execCommand(ExecCommandArgs.builder("printf '%s' \"hello \\\"world\\\"\"").build());
            assertEquals(0, echo.exitCode(), echo.stderr());
            assertEquals("hello \"world\"", echo.stdout());

            session.writeFile("note.txt", "note-body".getBytes(StandardCharsets.UTF_8));
            assertTrue(session.exists("note.txt"));
            assertArrayEquals("note-body".getBytes(StandardCharsets.UTF_8),
                    session.readFile("note.txt", 1024));

            session.execCommand(ExecCommandArgs.builder("mkdir -p sub").build());
            List<SandboxDirectoryEntry> entries = session.listDirectory(".");
            assertTrue(entries.stream().anyMatch(entry ->
                    "note.txt".equals(entry.name()) && SandboxDirectoryEntry.Type.FILE.wireValue().equals(entry.type())));
            assertTrue(entries.stream().anyMatch(entry ->
                    "sub".equals(entry.name()) && SandboxDirectoryEntry.Type.DIR.wireValue().equals(entry.type())));

            var failing = session.execCommand(ExecCommandArgs.builder("exit 3").build());
            assertEquals(3, failing.exitCode());
        }
    }

    @Test
    void snapshotRoundTripsWorkspace() {
        Assumptions.assumeTrue(daemonAndImageAvailable(),
                "docker daemon or " + IMAGE + " not available; integration test not run");
        try (var client = new DockerSandboxClient(
                DockerSandboxClientOptions.builder().image(IMAGE).build()).start()) {
            var session = client.createSession();
            session.writeFile("keep.txt", "payload".getBytes(StandardCharsets.UTF_8));
            byte[] snapshot = session.createSnapshot();
            assertTrue(snapshot.length > 0);

            session.execCommand(ExecCommandArgs.builder("rm -f keep.txt").build());
            assertFalse(session.exists("keep.txt"));

            session.restoreSnapshot(snapshot);
            assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8), session.readFile("keep.txt", 1024));
        }
    }
}
