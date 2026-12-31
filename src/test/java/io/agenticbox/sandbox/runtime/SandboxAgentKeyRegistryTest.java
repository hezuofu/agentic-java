package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Mirrors {@code agentKeys.ts} and {@code getPreparedAgent} in {@code runtime/manager.ts}. */
class SandboxAgentKeyRegistryTest {

    @BeforeEach
    void reset() {
        SandboxAgentKeyRegistry.resetForTests();
    }

    private static final class StubClient implements SandboxClient {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class NoopSession implements SandboxSession {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void writeFile(String path, byte[] content) {}

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            return List.of();
        }

        @Override
        public boolean exists(String path) {
            return true;
        }

        @Override
        public byte[] createSnapshot() {
            return new byte[] {1};
        }

        @Override
        public void restoreSnapshot(byte[] data) {}

        @Override
        public void close() {}
    }

    @Test
    void objectIdsAreStableAndDense() {
        Object first = new Object();
        Object second = new Object();

        int firstId = SandboxAgentKeyRegistry.objectId(first);
        int secondId = SandboxAgentKeyRegistry.objectId(second);

        assertEquals(firstId, SandboxAgentKeyRegistry.objectId(first), "the id never changes");
        assertTrue(secondId > firstId);
        assertEquals(Optional.of(firstId), SandboxAgentKeyRegistry.existingObjectId(first));
        assertFalse(SandboxAgentKeyRegistry.existingObjectId(new Object()).isPresent(),
            "looking a new object up must not assign an id");
    }

    @Test
    void oneAgentCannotRunTwiceAtOnce() {
        Object agent = new Object();

        int id = SandboxAgentKeyRegistry.acquire(agent, "writer");

        assertEquals(1, SandboxAgentKeyRegistry.activeRuns(agent));
        IllegalStateException conflict = assertThrows(IllegalStateException.class,
            () -> SandboxAgentKeyRegistry.acquire(agent, "writer"));
        assertTrue(conflict.getMessage().contains("SandboxAgent 'writer' cannot be reused concurrently"));
        assertEquals(id, SandboxAgentKeyRegistry.objectId(agent), "the id survives the refusal");

        SandboxAgentKeyRegistry.release(agent);
        assertEquals(0, SandboxAgentKeyRegistry.activeRuns(agent));
        assertFalse(assertDoesNotThrow(() -> SandboxAgentKeyRegistry.acquire(agent, "writer")) < 0,
            "a released agent can run again");
    }

    private static <T> T assertDoesNotThrow(java.util.function.Supplier<T> supplier) {
        return supplier.get();
    }

    @Test
    void releasesAreClampedAndUnknownAgentsAreIgnored() {
        Object agent = new Object();
        SandboxAgentKeyRegistry.acquire(agent, "writer");

        SandboxAgentKeyRegistry.release(agent);
        SandboxAgentKeyRegistry.release(agent);
        SandboxAgentKeyRegistry.release(new Object());

        assertEquals(0, SandboxAgentKeyRegistry.activeRuns(agent), "an unmatched release is not a deficit");
        SandboxAgentKeyRegistry.releaseAll(null);
        SandboxAgentKeyRegistry.releaseAll(List.of(agent));
    }

    @Test
    void keysAreAllocatedLikeTheReference() {
        List<Object> agents = List.of(new Object(), new Object(), new Object());
        Map<Integer, String> keys = SandboxAgentKeyRegistry.allocateAgentKeys(
            agents, List.of("writer", "writer", "reviewer"));

        Map<String, Object> byKey = SandboxAgentKeyRegistry.indexAgentsByKey(agents, keys);

        assertEquals(Set.of("writer", "writer_2", "reviewer"), byKey.keySet());
        assertEquals(agents.get(1), byKey.get("writer_2"), "the index points back at the same objects");
    }

    @Test
    void thePreparedCacheNeedsTheWholeTriple() {
        Object agent = new Object();
        Object session = new Object();
        PreparedAgentCache<String> cache = new PreparedAgentCache<>();

        cache.put(agent, session, "sig-1", "prepared");

        assertEquals(Optional.of("prepared"), cache.get(agent, session, "sig-1"));
        assertTrue(cache.get(agent, new Object(), "sig-1").isEmpty(), "a new session invalidates it");
        assertTrue(cache.get(agent, session, "sig-2").isEmpty(),
            "a manifest change invalidates the rendered filesystem view");
        assertTrue(cache.get(new Object(), session, "sig-1").isEmpty(),
            "a look-alike agent must not inherit another agent's prepared instance");
    }

    @Test
    void theManagerClaimIsIdempotentButAnotherManagerIsRefused() {
        Object identity = new Object();
        SandboxRuntimeManager first = new SandboxRuntimeManager(new StubClient());
        SandboxRuntimeManager second = new SandboxRuntimeManager(new StubClient());

        int agentId = first.acquireAgent(identity, "writer");

        assertEquals(agentId, first.acquireAgent(identity, "writer"), "a second prepare in one run is fine");
        assertEquals(Set.of(identity), first.acquiredAgentIdentities());

        UserError refusal = assertThrows(UserError.class, () -> second.acquireAgent(identity, "writer"));
        assertTrue(refusal.getMessage().contains("cannot be reused concurrently across runs"));

        first.releaseAgents();
        assertEquals(0, SandboxAgentKeyRegistry.activeRuns(identity));
        assertEquals(agentId, second.acquireAgent(identity, "writer"), "the next run may claim it");
        second.releaseAgents();
    }

    @Test
    void preparingReusesOnlyWhileSessionAndManifestAgree() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        Object identity = new Object();
        NoopSession session = new NoopSession();
        Manifest manifest = Manifest.builder().root("/workspace").build();
        manager.rememberPreparedAgent(identity, session, manifest, "prepared");

        assertEquals(Optional.of((Object) "prepared"), manager.preparedAgent(identity, session, manifest));
        assertEquals(1, manager.preparedAgentCount());

        Manifest changed = Manifest.builder().root("/workspace").putEnvironment("TOKEN", "t").build();
        assertTrue(manager.preparedAgent(identity, session, changed).isEmpty(),
            "an environment edit changes the rendered view");
        assertTrue(manager.preparedAgent(identity, new NoopSession(), manifest).isEmpty(),
            "a different session means a different sandbox");

        manager.clearPreparedAgents();
        assertEquals(0, manager.preparedAgentCount());
    }

    @Test
    void theManifestSignatureSeesFreezesAndAcknowledgements() {
        Manifest base = Manifest.builder().root("/workspace").build();
        assertEquals(SandboxManifestSignature.of(base), SandboxManifestSignature.of(
            Manifest.builder().root("/workspace").build()), "equal manifests sign equally");
        assertTrue(SandboxManifestSignature.isDefault(base), "an empty manifest is the default one");

        String baseSignature = SandboxManifestSignature.of(base);
        assertFalse(baseSignature.equals(SandboxManifestSignature.of(
            Manifest.builder().root("/workspace").putEnvironment("TOKEN", "t").build())),
            "environment values are part of the signature");
        assertFalse(baseSignature.equals(SandboxManifestSignature.of(
            Manifest.builder().root("/other").build())), "so is the root");
        assertEquals("null", SandboxManifestSignature.of(null));
    }

    @Test
    void finalizingReleasesClaimsAndPreparedInstances() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        Object identity = new Object();
        NoopSession session = new NoopSession();
        Manifest manifest = Manifest.builder().root("/workspace").build();
        manager.acquireAgent(identity, "writer");
        manager.rememberPreparedAgent(identity, session, manifest, "prepared");

        manager.finalizeRuntime(null);

        assertEquals(0, SandboxAgentKeyRegistry.activeRuns(identity));
        assertEquals(Set.of(), manager.acquiredAgentIdentities());
        assertEquals(0, manager.preparedAgentCount());
    }
}
