package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxPtySession;
import io.agenticbox.sandbox.session.WriteStdinArgs;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Covers the opt-in pipe-backed interactive session and its explicit refusal path. */
class UnixLocalPipePtyTest {

    @TempDir
    Path workspace;

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private UnixLocalSandbox sandbox(boolean pipePty) {
        return UnixLocalSandbox.builder(workspace, Manifest.create())
                .pipePty(pipePty)
                .build();
    }

    @Test
    void clientExposesPipePtyThroughOptionTail() {
        UnixLocalSandboxClient off = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder().workspaceBaseDir(workspace).build());
        UnixLocalSandboxClient on = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder()
                        .workspaceBaseDir(workspace)
                        .extra(java.util.Map.of("pipePty", true))
                        .build());

        UnixLocalSandboxClient.CreatedSession plain =
                off.createWithState(SandboxClientCreateArgs.of(Manifest.create()));
        UnixLocalSandboxClient.CreatedSession interactive =
                on.createWithState(SandboxClientCreateArgs.of(Manifest.create()));
        assertFalse(plain.session().supportsPty());
        assertTrue(interactive.session().supportsPty());
        plain.session().close();
        interactive.session().close();
    }

    @Test
    void ttyRequestsStayUnsupportedByDefault() {
        UnixLocalSandbox sandbox = sandbox(false);
        assertFalse(sandbox.supportsPty());
        assertThrows(SandboxUnsupportedFeatureError.class,
                () -> sandbox.execCommand(ExecCommandArgs.builder("echo hi").tty(true).build()));
        // writeStdin itself stays callable: non-tty background sessions produce session ids even
        // without PTY support; an unknown id is reported as a formatted failure.
        assertTrue(sandbox.writeStdin(WriteStdinArgs.of(0, "x"))
                .contains("write_stdin failed: session not found: 0"));
        sandbox.close();
    }

    @Test
    void pipeSessionRunsInitialCommandAndAcceptsMoreInput() {
        UnixLocalSandbox sandbox = sandbox(true);
        assertTrue(sandbox.supportsPty());
        assertTrue(sandbox instanceof SandboxPtySession);

        SandboxExecResult started = sandbox.execCommand(
                ExecCommandArgs.builder("echo first-marker").tty(true).yieldTimeMs(2_000L).build());
        assertNotNull(started.sessionId());
        assertTrue(started.output().contains("first-marker"), started.output());

        String typed = sandbox.writeStdin(
                new WriteStdinArgs(started.sessionId(), "echo second-marker\n", 1_500, null));
        assertTrue(typed.contains("second-marker"), typed);
        sandbox.close();
    }

    @Test
    void unknownSessionIdIsReportedAsFormattedFailure() {
        UnixLocalSandbox sandbox = sandbox(true);
        String response = sandbox.writeStdin(WriteStdinArgs.of(42, "x"));
        assertTrue(response.contains("write_stdin failed: session not found: 42"), response);
        assertTrue(response.contains("Process exited with code 1"), response);
        sandbox.close();
    }

    @Test
    void closeEndsInteractiveSessions() {
        UnixLocalSandbox sandbox = sandbox(true);
        SandboxExecResult started = sandbox.execCommand(
                ExecCommandArgs.builder("echo bye").tty(true).yieldTimeMs(1_000L).build());
        int sessionId = started.sessionId();
        sandbox.close();
        assertThrows(UserError.class, () -> sandbox.writeStdin(WriteStdinArgs.of(sessionId, "x")));
    }
}
