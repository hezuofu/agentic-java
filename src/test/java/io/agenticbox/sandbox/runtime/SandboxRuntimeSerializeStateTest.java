package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors {@code serializeState} in runtime/manager.ts. */
class SandboxRuntimeSerializeStateTest {

    private static class StubClient implements SandboxClient {
        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    /** A session that can describe itself, carrying one credential-bearing mount. */
    private static final class StatefulSession
            implements SandboxSession, SandboxSessionStateProvider {
        private final String id;

        StatefulSession(String id) {
            this.id = id;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            // Built once, like a real provider: identity-keyed state bookkeeping (unsafe markers) is
            // attached to this exact object.
            if (envelope == null) {
                envelope = SandboxSessionStateEnvelope.of("stub",
                    Map.of("entries", Map.of("data", Map.of(
                        "type", "mount",
                        "mountStrategy", Map.of("type", "in_container"),
                        "accessKeyId", "AKIAEXAMPLE"))),
                    Map.of("sessionId", id));
            }
            Map<String, Object> mount = new LinkedHashMap<>();
            mount.put("type", "mount");
            mount.put("mountStrategy", Map.of("type", "in_container"));
            mount.put("accessKeyId", "AKIAEXAMPLE");
            Map<String, Object> entries = new LinkedHashMap<>();
            entries.put("data", mount);
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("entries", entries);
            return envelope;
        }

        private SandboxSessionStateEnvelope envelope;

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException();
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
        public void close() {}
    }

    private static final class PlainSession implements SandboxSession {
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
        public void close() {}
    }

    @Test
    void serializesTheCurrentAgentAndEveryRegisteredKey() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        manager.adoptSession("writer_2", "writer", new StatefulSession("s2"), false);

        SerializedSandboxState state = manager.serializeState();

        assertEquals("stub", state.backendId());
        assertEquals("writer_2", state.currentAgentKey(), "adoption updates the current agent");
        assertEquals("writer", state.currentAgentName());
        assertEquals(Map.of("writer", "writer", "writer_2", "writer"),
            Map.of("writer", state.sessionsByAgent().get("writer").currentAgentName(),
                "writer_2", state.sessionsByAgent().get("writer_2").currentAgentName()));
        assertTrue(state.sessionsByAgent().get("writer").preservedOwnedSession());
        assertFalse(state.sessionsByAgent().get("writer_2").preservedOwnedSession());
        assertTrue(state.sessionsByAgent().get("writer").reuseLiveSession(),
            "live sessions are reusable");
        assertFalse(state.sessionsByAgent().get("writer").requiresFreshCreation());
    }

    @Test
    void serializationIsSanitizedBeforeItIsHandedBack() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);

        SerializedSandboxState state = manager.serializeState();

        @SuppressWarnings("unchecked")
        Map<String, Object> entries =
            (Map<String, Object>) state.sessionState().manifest().get("entries");
        @SuppressWarnings("unchecked")
        Map<String, Object> mount = (Map<String, Object>) entries.get("data");
        assertFalse(mount.containsKey("accessKeyId"), "credentials must not survive serialization");
        assertEquals(List.of("data"), state.sessionState().providerState().get(
            io.agenticbox.sandbox.mount.MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS));
    }

    @Test
    void returnsNullWhenNoSessionOrNoEnvelopeIsAvailable() {
        SandboxRuntimeManager empty = new SandboxRuntimeManager(new StubClient());
        assertNull(empty.serializeState(), "no current session means no state");

        SandboxRuntimeManager opaque = new SandboxRuntimeManager(new StubClient());
        opaque.adoptSession("writer", "writer", new PlainSession(), false);
        assertNull(opaque.serializeState(), "a backend that cannot describe its session yields null");
    }

    /** Client whose environment is prepared on its own side, so trust comes from the caller. */
    private static final class ClientPreparedClient extends StubClient {
        @Override
        public boolean preparesEnvironment() {
            return true;
        }
    }

    private static io.agenticbox.sandbox.manifest.Manifest manifestWithToken(String token) {
        return io.agenticbox.sandbox.manifest.Manifest.create().toBuilder()
            .putEnvironment("TOKEN", token)
            .build();
    }

    @Test
    void aliasesThatAgreeOnTrustedAuthorityStayReusable() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new ClientPreparedClient());
        StatefulSession shared = new StatefulSession("s1");
        manager.adoptSession("a", "a", shared, true);
        manager.adoptSession("b", "b", shared, true);
        io.agenticbox.sandbox.manifest.Manifest trusted = manifestWithToken("same");

        SerializedSandboxState state = manager.serializeState(true, key -> trusted, java.util.Set.of());

        assertTrue(state.sessionsByAgent().get("a").reuseLiveSession());
        assertTrue(state.sessionsByAgent().get("b").reuseLiveSession());
    }

    @Test
    void aliasesThatDisagreeOnTrustedAuthorityAreNotReusable() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new ClientPreparedClient());
        StatefulSession shared = new StatefulSession("s1");
        manager.adoptSession("a", "a", shared, true);
        manager.adoptSession("b", "b", shared, true);
        java.util.Map<String, io.agenticbox.sandbox.manifest.Manifest> trustedByKey = java.util.Map.of(
            "a", manifestWithToken("one"),
            "b", manifestWithToken("two"));

        SerializedSandboxState state =
            manager.serializeState(true, trustedByKey::get, java.util.Set.of());

        assertFalse(state.sessionsByAgent().get("a").reuseLiveSession(),
            "one container cannot be described by two disagreeing trusted manifests");
        assertFalse(state.sessionsByAgent().get("b").reuseLiveSession());
    }

    /** Client whose persistence and reuse opinions are controllable. */
    private static final class OpinionatedClient extends StubClient {
        boolean canPersist = true;
        boolean canReuse = true;
        boolean freshCreationOnRejection;
        String expectedTrustedToken;

        @Override
        public boolean canPersistOwnedSessionState(SandboxSessionStateEnvelope state) {
            return canPersist;
        }

        @Override
        public boolean canReusePreservedOwnedSession(
            SandboxSessionStateEnvelope state, io.agenticbox.sandbox.manifest.Manifest trustedManifest) {
            if (expectedTrustedToken != null) {
                org.junit.jupiter.api.Assertions.assertEquals(expectedTrustedToken,
                    trustedManifest == null ? null : trustedManifest.resolveEnvironment(Map.of()).get("TOKEN"));
            }
            return canReuse;
        }

        @Override
        public boolean preservedOwnedSessionReuseRejectionRequiresFreshCreation() {
            return freshCreationOnRejection;
        }
    }

    @Test
    void aClientThatCannotReuseItsHandleSerializesItAsNotReusable() {
        OpinionatedClient client = new OpinionatedClient();
        client.canReuse = false;
        client.freshCreationOnRejection = true;
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);

        SerializedSessionEntry entry = manager.serializeState().sessionsByAgent().get("writer");

        assertTrue(entry.preservedOwnedSession());
        assertFalse(entry.reuseLiveSession(), "the backend said the handle cannot be reused");
        assertTrue(entry.requiresFreshCreation(),
            "and because the backend cannot rebuild it, the entry demands a fresh container");
    }

    @Test
    void aRefusedHandleStaysResumableWhenTheBackendCanRebuildIt() {
        OpinionatedClient client = new OpinionatedClient();
        client.canReuse = false;
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);

        SerializedSessionEntry entry = manager.serializeState().sessionsByAgent().get("writer");

        assertFalse(entry.reuseLiveSession());
        assertFalse(entry.requiresFreshCreation(),
            "resuming from state is still allowed, only live reuse is off");
    }

    @Test
    void theReuseDecisionIsSharedAcrossAliasesOfOneSession() {
        OpinionatedClient client = new OpinionatedClient();
        client.canReuse = false;
        client.freshCreationOnRejection = true;
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        StatefulSession shared = new StatefulSession("s1");
        manager.adoptSession("writer", "writer", shared, true);
        manager.adoptSession("writer_2", "writer", shared, true);

        Map<String, SerializedSessionEntry> entries = manager.serializeState().sessionsByAgent();

        assertFalse(entries.get("writer").reuseLiveSession());
        assertFalse(entries.get("writer_2").reuseLiveSession(),
            "two keys on one container cannot disagree about reuse");
        assertTrue(entries.get("writer_2").requiresFreshCreation(),
            "and the fresh-creation verdict propagates to every alias");
    }

    @Test
    void ownedSessionsThatCannotBePersistedAreLeftOut() {
        OpinionatedClient client = new OpinionatedClient();
        client.canPersist = false;
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        manager.adoptSession("writer_2", "writer", new StatefulSession("s2"), false);

        SerializedSandboxState state = manager.serializeState(false, null, java.util.Set.of());

        assertFalse(state.sessionsByAgent().containsKey("writer"),
            "an owned session the backend cannot persist must not be written as resumable");
        assertTrue(state.sessionsByAgent().containsKey("writer_2"),
            "non-owned entries are still described");
        assertFalse(state.sessionsByAgent().get("writer_2").preservedOwnedSession(),
            "includeOwnedSessions=false means nothing is marked preserved");
    }

    @Test
    void aRetainedKeyKeepsItsPreservedEntryButLosesLiveReuse() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        manager.adoptSession("other", "other", new StatefulSession("s2"), true);

        SerializedSandboxState state = manager.serializeState(
            true, null, java.util.Set.of("writer"));

        SerializedSessionEntry retained = state.sessionsByAgent().get("writer");
        assertTrue(retained.preservedOwnedSession());
        assertFalse(retained.reuseLiveSession(),
            "its session is being released, so the next turn resumes it from state");
        assertTrue(state.sessionsByAgent().get("other").reuseLiveSession());
    }

    @Test
    void theAgentTrustedManifestReachesTheReuseHook() {
        OpinionatedClient client = new OpinionatedClient();
        client.expectedTrustedToken = "fresh";
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        io.agenticbox.sandbox.manifest.Manifest trusted =
            io.agenticbox.sandbox.manifest.Manifest.builder().root("/workspace")
                .putEnvironment("TOKEN", "fresh").build();

        SerializedSandboxState state = manager.serializeState(true, key -> trusted, java.util.Set.of());

        assertTrue(state.sessionsByAgent().get("writer").reuseLiveSession());
    }

    private static SandboxSessionStateEnvelope envelopeWithVersion(String backendId, int version) {
        return new SandboxSessionStateEnvelope(
            version, backendId, false,
            Map.of("entries", Map.of("data", Map.of("type", "mount",
                "mountStrategy", Map.of("type", "in_container")))),
            null, null, null, false, Map.of(), Map.of("sessionId", backendId + "-" + version));
    }

    private static SerializedSessionEntry previousEntry(
        String agentKey, SandboxSessionStateEnvelope envelope, boolean preserved
    ) {
        return new SerializedSessionEntry(
            envelope.backendId(), agentKey, agentKey, envelope, preserved, true, false);
    }

    private static SerializedSandboxState previousState(
        String backendId, String currentAgentKey, SerializedSessionEntry... entries
    ) {
        Map<String, SerializedSessionEntry> byAgent = new LinkedHashMap<>();
        for (SerializedSessionEntry entry : entries) {
            byAgent.put(entry.currentAgentKey(), entry);
        }
        return new SerializedSandboxState(
            backendId, currentAgentKey, currentAgentKey,
            envelopeWithVersion(backendId, 6), byAgent);
    }

    @Test
    void entriesForAgentsThisTurnNeverTouchedAreCarriedForward() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        SerializedSandboxState previous = previousState(
            "stub", "handoff", previousEntry("handoff", envelopeWithVersion("stub", 6), false));

        SerializedSandboxState state = manager.serializeState(previous, true, null, java.util.Set.of());

        assertTrue(state.sessionsByAgent().containsKey("handoff"),
            "a handoff agent absent from this turn must keep its session in the next write");
        assertTrue(state.sessionsByAgent().containsKey("writer"));
        assertEquals("handoff", state.sessionsByAgent().get("handoff").currentAgentName());
    }

    @Test
    void entriesFromAnotherBackendAreNotCarriedForward() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        SerializedSandboxState previous = previousState(
            "other", "handoff", previousEntry("handoff", envelopeWithVersion("other", 6), false));

        SerializedSandboxState state = manager.serializeState(previous, true, null, java.util.Set.of());

        assertFalse(state.sessionsByAgent().containsKey("handoff"),
            "state written by a different backend cannot be handed to this client");
        assertTrue(state.sessionsByAgent().containsKey("writer"));
    }

    @Test
    void legacyEntriesAreDroppedInsteadOfBeingResumed() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        SerializedSandboxState previous = previousState("stub", "ancient",
            previousEntry("ancient", envelopeWithVersion("stub", 3), false),
            previousEntry("recent", envelopeWithVersion("stub", 5), false),
            previousEntry("current", envelopeWithVersion("stub", 6), false));

        SerializedSandboxState state = manager.serializeState(previous, true, null, java.util.Set.of());

        assertFalse(state.sessionsByAgent().containsKey("ancient"),
            "a pre-redaction topology cannot be trusted, so the entry is dropped");
        assertTrue(state.sessionsByAgent().containsKey("recent"), "version 5 is still resumable");
        assertTrue(state.sessionsByAgent().containsKey("current"));
    }

    @Test
    void preservedPreviousEntriesSurviveOnlyWhenTheCallerRetainsThem() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        SerializedSandboxState previous = previousState("stub", "released",
            previousEntry("released", envelopeWithVersion("stub", 6), true));

        SerializedSandboxState dropped = manager.serializeState(false, null, java.util.Set.of());
        SerializedSandboxState kept = manager.serializeState(
            previous, false, null, java.util.Set.of("released"));

        assertFalse(dropped.sessionsByAgent().containsKey("released"));
        assertTrue(kept.sessionsByAgent().containsKey("released"),
            "a key the caller retains is written even while owned sessions are released");
    }

    @Test
    void preservedPreviousEntriesAreDroppedWhenOwnedSessionsAreReleased() {
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new StubClient());
        manager.adoptSession("writer", "writer", new StatefulSession("s1"), true);
        SerializedSandboxState previous = previousState("stub", "gone",
            previousEntry("gone", envelopeWithVersion("stub", 6), true));

        SerializedSandboxState state = manager.serializeState(previous, false, null, java.util.Set.of());

        assertFalse(state.sessionsByAgent().containsKey("gone"),
            "an owned session that was released must not be promised as resumable");
    }

    @Test
    void anUnsafeStateIsNeverSerializedAsReusable() {
        OpinionatedClient client = new OpinionatedClient();
        SandboxRuntimeManager manager = new SandboxRuntimeManager(client);
        StatefulSession session = new StatefulSession("s1");
        manager.adoptSession("writer", "writer", session, true);
        io.agenticbox.sandbox.mount.SandboxStateAccess.markUnsafe(session.stateEnvelope());

        SerializedSessionEntry entry = manager.serializeState().sessionsByAgent().get("writer");

        assertFalse(entry.reuseLiveSession());
        assertFalse(entry.requiresFreshCreation(),
            "unsafe state only blocks reuse; whether a fresh container is needed is the backend's call");
    }
}
