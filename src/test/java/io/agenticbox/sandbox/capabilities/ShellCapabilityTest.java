package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Agent;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxPtySession;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.WriteStdinArgs;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tool surface and span behaviour of the shell capability. */
class ShellCapabilityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Records the exec args and returns a canned result. */
    private static class RecordingSession implements SandboxSession {
        final List<ExecCommandArgs> calls = new ArrayList<>();
        SandboxExecResult result = SandboxExecResult.builder()
                .output("done").exitCode(0).build();
        boolean pty;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public boolean supportsPty() {
            return pty;
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            calls.add(args);
            return result;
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
            throw new UnsupportedOperationException();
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
        public void close() {
        }
    }

    /** Adds the PTY hook. */
    private static final class PtySession extends RecordingSession implements SandboxPtySession {
        final List<WriteStdinArgs> stdin = new ArrayList<>();

        @Override
        public String writeStdin(WriteStdinArgs args) {
            stdin.add(args);
            return "polled";
        }
    }

    private static JsonNode run(Agent.Tool tool, String arguments) throws Exception {
        return tool.handler().run(new Agent.Context("run", "agent", "call", null),
                MAPPER.readTree(arguments));
    }

    @Test
    void refusesWithoutABoundSession() {
        assertThrows(io.agenticbox.sandbox.error.SandboxConfigurationError.class,
                () -> ShellCapability.shell().tools());
    }

    @Test
    void typeFactoryAndInstructionsMatchTheReference() {
        assertEquals("shell", ShellCapability.shell().type());
        String instructions = ShellCapability.shell().instructions(null);
        assertTrue(instructions.startsWith("When using the shell:"));
        assertTrue(instructions.contains("- Use `exec_command` for shell execution."));
        assertTrue(instructions.contains("`rg --files`"));
    }

    @Test
    void execCommandDefaultsToALoginNonTtyShell() throws Exception {
        RecordingSession session = new RecordingSession();
        ShellCapability capability = ShellCapability.shell();
        capability.bind(session);
        Agent.Tool tool = assertInstanceOf(Agent.Tool.class, capability.tools().get(0));
        assertEquals("exec_command", tool.spec().name());

        JsonNode output = run(tool, "{\"cmd\": \"ls\"}");
        assertTrue(output.asText().contains("Output:\ndone"), output.asText());
        ExecCommandArgs args = session.calls.get(0);
        assertEquals("ls", args.cmd());
        assertTrue(args.loginOrDefault());
        assertFalse(args.ttyOrDefault());
        assertEquals(10_000L, args.yieldTimeMs());
    }

    @Test
    void execCommandPassesEveryExplicitField() throws Exception {
        RecordingSession session = new RecordingSession();
        ShellCapability capability = ShellCapability.shell();
        capability.bind(session).bindRunAs("alice");
        Agent.Tool tool = assertInstanceOf(Agent.Tool.class, capability.tools().get(0));

        run(tool, "{\"cmd\": \"pwd\", \"workdir\": \"/workspace/sub\", \"shell\": \"/bin/sh\","
                + " \"login\": false, \"tty\": true, \"yield_time_ms\": 25,"
                + " \"max_output_tokens\": 7}");
        ExecCommandArgs args = session.calls.get(0);
        assertEquals("/workspace/sub", args.workdir());
        assertEquals("/bin/sh", args.shell());
        assertFalse(args.loginOrDefault());
        assertTrue(args.ttyOrDefault());
        assertEquals(25L, args.yieldTimeMs());
        assertEquals(7, args.maxOutputTokens());
        assertEquals("alice", args.runAs());
    }

    @Test
    void execCommandRejectsAnEmptyCommand() {
        RecordingSession session = new RecordingSession();
        ShellCapability capability = ShellCapability.shell();
        capability.bind(session);
        Agent.Tool tool = assertInstanceOf(Agent.Tool.class, capability.tools().get(0));
        assertThrows(io.agenticbox.error.UserError.class,
                () -> run(tool, "{\"cmd\": \"\"}"));
    }

    @Test
    void writeStdinIsOfferedOnlyForPtySessions() {
        RecordingSession plain = new RecordingSession();
        ShellCapability capability = ShellCapability.shell();
        capability.bind(plain);
        assertEquals(1, capability.tools().size());

        PtySession pty = new PtySession();
        pty.pty = true;
        ShellCapability ptyCapability = ShellCapability.shell();
        ptyCapability.bind(pty);
        assertEquals(2, ptyCapability.tools().size());

        // The hook alone is enough: a backend that polls non-tty background sessions still needs
        // the tool even though it does not claim a terminal.
        PtySession pipeOnly = new PtySession();
        pipeOnly.pty = false;
        ShellCapability pipeOnlyCapability = ShellCapability.shell();
        pipeOnlyCapability.bind(pipeOnly);
        assertEquals(2, pipeOnlyCapability.tools().size());

        // PTY claimed without the hook still offers nothing to write to.
        RecordingSession claimed = new RecordingSession();
        claimed.pty = true;
        ShellCapability claimedCapability = ShellCapability.shell();
        claimedCapability.bind(claimed);
        assertEquals(1, claimedCapability.tools().size());
    }

    @Test
    void writeStdinDefaultsCharsAndYieldTime() throws Exception {
        PtySession pty = new PtySession();
        pty.pty = true;
        ShellCapability capability = ShellCapability.shell();
        capability.bind(pty);
        Agent.Tool tool = assertInstanceOf(Agent.Tool.class, capability.tools().get(1));
        assertEquals("write_stdin", tool.spec().name());

        assertEquals("polled", run(tool, "{\"session_id\": 42}").asText());
        WriteStdinArgs args = pty.stdin.get(0);
        assertEquals(42L, args.sessionId());
        assertEquals("", args.chars());
        assertEquals(250, args.yieldTimeMs());
    }

    @Test
    void configureToolsSeesTheBuiltTools() {
        RecordingSession session = new RecordingSession();
        ShellCapability capability = new ShellCapability(
                ShellArgs.of(tools -> tools.subList(0, 0)));
        capability.bind(session);
        assertTrue(capability.tools().isEmpty());
    }

    @Test
    void execCommandAnchorsTheWorkdirToTheWorkspaceScope() throws Exception {
        RecordingSession session = new RecordingSession();
        ShellCapability capability = ShellCapability.shell();
        capability.bind(session).bindWorkspaceScope(
                io.agenticbox.sandbox.workspace.SandboxWorkspaceScope.fromCwd("work"));
        Agent.Tool tool = assertInstanceOf(Agent.Tool.class, capability.tools().get(0));

        run(tool, "{\"cmd\": \"ls\", \"workdir\": \"sub\"}");
        assertEquals("work/sub", session.calls.get(0).workdir());
    }
}
