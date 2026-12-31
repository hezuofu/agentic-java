package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.SandboxAgent;
import io.agenticbox.sandbox.SandboxAgentOptions;
import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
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
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins the sandbox resume path: a durable checkpoint carries the serialized sandbox state, the
 * resumed run reads it back, adopts the preserved session instead of creating a second sandbox, and
 * a pending call for a tool the resumed agent no longer configures is rebuilt as a placeholder from
 * the checkpoint's serialized tool metadata instead of rejecting the checkpoint.
 */
class RunnerSandboxResumeTest {

    private static final class FakeSession implements SandboxSession, SandboxSessionStateProvider {
        final Manifest manifest;
        int closeCount;

        FakeSession(Manifest manifest) {
            this.manifest = manifest;
        }

        @Override public String backendId() { return "stub"; }

        @Override public SandboxExecResult execCommand(ExecCommandArgs args) {
            return SandboxExecResult.builder().output("ok").stdout("ok")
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

    /** A client that can both create and reattach sessions; counts each call. */
    private static final class ResumingClient implements SandboxClient, SandboxResumeClient {
        final Manifest manifest;
        final List<FakeSession> created = new ArrayList<>();
        final List<FakeSession> resumed = new ArrayList<>();
        int createCalls;
        int resumeCalls;

        ResumingClient(Manifest manifest) {
            this.manifest = manifest;
        }

        @Override public String backendId() { return "stub"; }

        @Override public SandboxSession create(SandboxClientCreateArgs args) {
            createCalls++;
            var session = new FakeSession(manifest);
            created.add(session);
            return session;
        }

        @Override public SandboxSession resume(ResumeArgs args) {
            resumeCalls++;
            var session = new FakeSession(manifest);
            resumed.add(session);
            return session;
        }
    }

    /** A client that cannot reattach: a preserved session falls back to a fresh creation. */
    private static final class CreatingClient implements SandboxClient {
        final Manifest manifest;
        final List<FakeSession> created = new ArrayList<>();
        int createCalls;

        CreatingClient(Manifest manifest) {
            this.manifest = manifest;
        }

        @Override public String backendId() { return "stub"; }

        @Override public SandboxSession create(SandboxClientCreateArgs args) {
            createCalls++;
            var session = new FakeSession(manifest);
            created.add(session);
            return session;
        }
    }

    /** Contributes one function tool that always asks for approval, so a run parks on it. */
    private static final class ApprovalToolCapability extends Capability {
        final AtomicInteger executions = new AtomicInteger();

        @Override public String type() { return "approval-test"; }

        @Override public List<Object> tools() {
            Model.ToolSpec spec = new Model.ToolSpec("ephemeral_tool", "A guarded tool", Agent.objectSchema());
            Agent.Handler handler = (context, arguments) -> {
                executions.incrementAndGet();
                return Agent.json("wrote");
            };
            Agent.ApprovalPolicy approval = (context, arguments) -> true;
            return List.of(new Agent.Tool(spec, handler, approval, null, null, null, null));
        }
    }

    private static Agent baseAgent(AtomicInteger requests) {
        return Agent.builder("writer")
                .instructions("Base instructions.")
                .model(request -> {
                    if (requests.incrementAndGet() == 1) {
                        return new Model.Response(List.of(Model.Response.call(
                                "c1", "ephemeral_tool", Agent.json(Map.of()))),
                                new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();
    }

    @Test
    void aDurableSandboxCheckpointResumesIntoThePreservedSession() {
        var manifest = Manifest.builder().root("/workspace").build();
        var client = new ResumingClient(manifest);
        var requests = new AtomicInteger();
        var capability = new ApprovalToolCapability();
        var sandboxAgent = new SandboxAgent(SandboxAgentOptions.builder(baseAgent(requests))
                .defaultManifest(manifest)
                .capabilities(List.of(capability))
                .build());
        var durable = new Runner.DurableApprovals("sandbox-resume-test", new CheckpointStore.Memory());
        var config = Runner.Config.builder()
                .sandbox(SandboxRunConfig.forManifest(manifest).withClient(client))
                .durable(durable)
                .build();

        var firstRunner = new Runner(config, sandboxAgent);
        var paused = assertInstanceOf(Runner.Paused.class, firstRunner.run("writer", "start"));
        assertNotNull(paused.checkpoint(), "the approval pause is stored durably as a checkpoint");
        assertEquals(1, client.createCalls, "the first turn creates the sandbox");
        assertEquals(0, capability.executions.get(), "the guarded tool did not run before approval");
        assertEquals(0, client.created.get(0).closeCount,
                "the interrupted turn preserves its session instead of closing it");

        // A fresh runner stands in for a new process: it has no in-memory knowledge of the first run.
        var resumedAgent = new SandboxAgent(SandboxAgentOptions.builder(baseAgent(requests))
                .defaultManifest(manifest)
                .capabilities(List.of(capability))
                .build());
        var secondRunner = new Runner(config, resumedAgent);
        var completed = assertInstanceOf(Runner.Completed.class,
                secondRunner.resume(paused.checkpoint(), true, null, null, null));

        assertEquals("done", completed.finalOutput().asText());
        assertEquals(1, client.createCalls, "resuming reuses the preserved sandbox instead of creating one");
        assertEquals(1, client.resumeCalls, "the preserved session is reattached through the client");
        assertEquals(1, capability.executions.get(), "the approved call runs once, on the resumed run");
        assertEquals(1, client.resumed.get(0).closeCount, "the resumed session is closed when the run completes");

        var sandboxState = completed.sandboxState();
        assertNotNull(sandboxState, "the completed result still carries the sandbox runtime state");
        assertEquals("writer", sandboxState.currentAgentKey());
        assertTrue(sandboxState.sessionsByAgent().containsKey("writer"));
    }

    @Test
    void aPendingCallTheResumedSandboxAgentNoLongerConfiguresIsRehydratedAsAPlaceholder() {
        var manifest = Manifest.builder().root("/workspace").build();
        var client = new CreatingClient(manifest);
        var requests = new AtomicInteger();
        var capability = new ApprovalToolCapability();
        var firstSandboxAgent = new SandboxAgent(SandboxAgentOptions.builder(baseAgent(requests))
                .defaultManifest(manifest)
                .capabilities(List.of(capability))
                .build());
        var durable = new Runner.DurableApprovals("sandbox-rehydrate-test", new CheckpointStore.Memory());
        var config = Runner.Config.builder()
                .sandbox(SandboxRunConfig.forManifest(manifest).withClient(client))
                .durable(durable)
                .build();

        var firstRunner = new Runner(config, firstSandboxAgent);
        var paused = assertInstanceOf(Runner.Paused.class, firstRunner.run("writer", "start"));
        assertEquals(1, client.createCalls);

        // The resumed run keeps the sandbox agent but no longer configures the tool the parked call
        // names, so restore has to rebuild it from the checkpoint's serialized tool metadata.
        var resumedSandboxAgent = new SandboxAgent(SandboxAgentOptions.builder(baseAgent(requests))
                .defaultManifest(manifest)
                .capabilities(List.of())
                .build());
        var secondRunner = new Runner(config, resumedSandboxAgent);
        var completed = assertInstanceOf(Runner.Completed.class,
                secondRunner.resume(paused.checkpoint(), true, null, null, null));

        assertEquals("done", completed.finalOutput().asText(),
                "the placeholder fails loudly as a tool result instead of rejecting the checkpoint");
        assertEquals(0, capability.executions.get(), "the original tool never runs on the resumed run");
        assertTrue(completed.newItems().stream().anyMatch(item ->
                        item.kind() == Model.Kind.TOOL_RESULT
                                && item.data().asText().contains("An error occurred while running the tool.")),
                "invoking the placeholder ends in a tool error result: " + completed.newItems());
    }
}
