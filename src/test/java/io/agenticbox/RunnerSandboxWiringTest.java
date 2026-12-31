package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.SandboxAgent;
import io.agenticbox.sandbox.SandboxAgentOptions;
import io.agenticbox.sandbox.capabilities.ShellCapability;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxRunConfig;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins the runner's sandbox wiring: a sandbox agent registered with the runner is prepared through
 * {@link io.agenticbox.sandbox.runtime.SandboxRuntimeManager}, its capability tools are advertised
 * to the model and executed against the live session, the model sees the composed sandbox
 * instructions, and the result carries the sandbox session's agent key.
 */
class RunnerSandboxWiringTest {

    private static final class FakeSession implements SandboxSession, SandboxSessionStateProvider {
        final Manifest manifest;
        final List<String> commands = new ArrayList<>();
        int closeCount;

        FakeSession(Manifest manifest) {
            this.manifest = manifest;
        }

        @Override public String backendId() { return "stub"; }

        @Override public SandboxExecResult execCommand(ExecCommandArgs args) {
            commands.add(args.cmd());
            String output = "ran:" + args.cmd();
            return SandboxExecResult.builder().output(output).stdout(output)
                    .wallTimeSeconds(0.01).exitCode(0).build();
        }

        @Override public byte[] readFile(String path, long maxBytes) { return new byte[0]; }

        @Override public void writeFile(String path, byte[] content) {}

        @Override public List<SandboxDirectoryEntry> listDirectory(String path) { return List.of(); }

        @Override public boolean exists(String path) { return true; }

        @Override public byte[] createSnapshot() { return new byte[0]; }

        @Override public void restoreSnapshot(byte[] data) {}

        @Override public void close() { closeCount++; }

        @Override public SandboxSessionStateEnvelope stateEnvelope() {
            return SandboxSessionStateEnvelope.of(
                    "stub", ManifestRecords.serialize(manifest).record(), Map.of());
        }
    }

    private static final class FakeClient implements SandboxClient {
        final List<FakeSession> created = new ArrayList<>();

        @Override public String backendId() { return "stub"; }

        @Override public SandboxSession create(SandboxClientCreateArgs args) {
            Manifest manifest = args.manifest() == null
                    ? Manifest.builder().root("/workspace").build() : args.manifest();
            var session = new FakeSession(manifest);
            created.add(session);
            return session;
        }
    }

    @Test
    void aSandboxAgentIsPreparedThroughTheRuntimeManagerAndItsShellToolRuns() {
        var client = new FakeClient();
        var manifest = Manifest.builder().root("/workspace").build();
        var requests = new ArrayList<Model.Request>();
        Agent base = Agent.builder("writer")
                .instructions("Base instructions.")
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(List.of(Model.Response.call(
                                "c1", "exec_command", Agent.json(Map.of("cmd", "echo hi")))),
                                new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();
        var sandboxAgent = new SandboxAgent(SandboxAgentOptions.builder(base)
                .defaultManifest(manifest)
                .capabilities(List.of(ShellCapability.shell()))
                .build());
        var config = Runner.Config.builder()
                .sandbox(SandboxRunConfig.forManifest(manifest).withClient(client))
                .build();
        var runner = new Runner(config, sandboxAgent);

        var result = runner.run("writer", "start");

        var completed = assertInstanceOf(Runner.Completed.class, result);
        assertEquals("done", completed.finalOutput().asText());
        assertEquals(1, client.created.size(), "one sandbox session is created for the agent");
        var session = client.created.get(0);
        assertEquals(List.of("echo hi"), session.commands, "the capability shell tool ran in the session");
        assertEquals(1, session.closeCount, "the owned session is closed when the run completes");

        assertTrue(requests.get(0).tools().stream().anyMatch(tool -> "exec_command".equals(tool.name())),
                "the shell capability's tool is advertised to the model: " + requests.get(0).tools());
        assertTrue(requests.get(0).instructions().contains("# Filesystem"),
                "the sandbox instructions include the rendered filesystem section");
        assertTrue(requests.get(1).history().stream().anyMatch(item ->
                        item.kind() == Model.Kind.TOOL_RESULT
                                && item.data().asText().contains("ran:echo hi")),
                "the model receives the sandbox tool's output on the next turn");

        var sandboxState = completed.sandboxState();
        assertNotNull(sandboxState, "the completed result carries the sandbox runtime state");
        assertEquals("writer", sandboxState.currentAgentKey());
        assertTrue(sandboxState.sessionsByAgent().containsKey("writer"));
    }

    @Test
    void aSandboxAgentWithoutSandboxConfigFailsWithTheReferenceMessage() {
        var requests = new ArrayList<Model.Request>();
        Agent base = Agent.builder("writer")
                .model(request -> {
                    requests.add(request);
                    return Model.Response.text("done");
                })
                .build();
        var sandboxAgent = new SandboxAgent(SandboxAgentOptions.builder(base)
                .capabilities(List.of(ShellCapability.shell()))
                .build());
        var runner = new Runner(Runner.Config.builder().build(), sandboxAgent);

        var failure = org.junit.jupiter.api.Assertions.assertThrows(
                io.agenticbox.error.UserError.class, () -> runner.run("writer", "start"));

        assertTrue(failure.getMessage().contains("SandboxAgent execution requires `RunConfig.sandbox`."),
                failure.getMessage());
        assertTrue(requests.isEmpty(), "no model call happens before the sandbox requirement fails");
    }
}
