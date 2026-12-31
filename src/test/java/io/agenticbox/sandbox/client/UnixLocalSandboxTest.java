package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxInvalidManifestPathError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxExecResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UnixLocalSandboxTest {

    @TempDir
    Path tempDir;

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private UnixLocalSandbox sandbox() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        return UnixLocalSandbox.builder(tempDir, manifest).build();
    }

    @Test
    void writesAndReadsWithinWorkspace() {
        UnixLocalSandbox sandbox = sandbox();
        byte[] content = "hello".getBytes(StandardCharsets.UTF_8);
        sandbox.writeFile("hello.txt", content);
        assertArrayEquals(content, sandbox.readFile("hello.txt", 0));
        sandbox.close();
    }

    @Test
    void rejectsPathEscapeOnWrite() {
        UnixLocalSandbox sandbox = sandbox();
        assertThrows(SandboxInvalidManifestPathError.class,
                () -> sandbox.writeFile("/etc/escape.txt", new byte[]{1}));
        sandbox.close();
    }

    @Test
    void nonzeroExitCodeIsReturnedNotThrown() {
        UnixLocalSandbox sandbox = sandbox();
        SandboxExecResult result = sandbox.execCommand(
                ExecCommandArgs.builder("exit 3").build());
        assertNotNull(result.exitCode());
        assertTrue(result.exitCode() != 0, String.valueOf(result.exitCode()));
        sandbox.close();
    }

    @Test
    void truncatesOutputToTheTokenBudget() {
        UnixLocalSandbox sandbox = sandbox();
        String cmd = windows()
                ? "for /L %i in (1,1,300) do @echo line-%i-filler-filler-filler"
                : "for i in $(seq 1 300); do echo line-$i-filler-filler-filler; done";
        SandboxExecResult result = sandbox.execCommand(
                ExecCommandArgs.builder(cmd).maxOutputTokens(20).build());
        assertTrue(result.output().contains("tokens truncated"), result.output());
        assertNotNull(result.originalTokenCount());
        sandbox.close();
    }

    @Test
    void commandOutlivingItsYieldReturnsASessionId() {
        UnixLocalSandbox sandbox = sandbox();
        String cmd = windows()
                ? "powershell -NoProfile -Command \"Start-Sleep -Milliseconds 400; 'late-marker'\""
                : "sleep 0.4; echo late-marker";

        SandboxExecResult started = sandbox.execCommand(
                ExecCommandArgs.builder(cmd).yieldTimeMs(50L).build());
        assertNotNull(started.sessionId(), "a command still running at the yield deadline keeps a session");

        String polled = sandbox.writeStdin(
                io.agenticbox.sandbox.session.WriteStdinArgs.of(started.sessionId(), ""));
        assertTrue(polled.contains("Process running with session ID " + started.sessionId())
                        || polled.contains("Process exited with code 0"),
                polled);

        String finalPoll = sandbox.writeStdin(
                new io.agenticbox.sandbox.session.WriteStdinArgs(started.sessionId(), "", 5_000, null));
        assertTrue(finalPoll.contains("late-marker"), finalPoll);
        sandbox.close();
    }

    @Test
    void ctrlCInterruptsABackgroundProcess() {
        assumeFalse(windows(), "SIGINT delivery needs the POSIX kill utility");
        UnixLocalSandbox sandbox = sandbox();
        SandboxExecResult started = sandbox.execCommand(
                ExecCommandArgs.builder("exec sleep 5").yieldTimeMs(100L).build());
        assertNotNull(started.sessionId());

        String response = sandbox.writeStdin(
                new io.agenticbox.sandbox.session.WriteStdinArgs(started.sessionId(), "\u0003", 3_000, null));
        assertTrue(response.contains("Process exited with code 130")
                || response.contains("Process exited with code"), response);
        sandbox.close();
    }

    @Test
    void executesShellCommand() {
        UnixLocalSandbox sandbox = sandbox();
        String java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java")
                .toString();
        String quoted = "\"" + java + "\" -version";
        SandboxExecResult result = sandbox.execCommand(ExecCommandArgs.builder(quoted).build());
        assertTrue(result.output().contains("version"));
        sandbox.close();
    }
}
