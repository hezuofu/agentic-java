package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxManifestApplier;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/** Mirrors applying an additive manifest update to an already-running provided session. */
class SessionManifestHostTest {

    private static class BaseSession implements SandboxSession {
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
            return new byte[0];
        }

        @Override
        public void restoreSnapshot(byte[] data) {}

        @Override
        public void close() {}
    }

    /** Session that exposes its state and can apply a delta itself. */
    private static final class ApplierSession extends BaseSession
        implements SandboxSessionStateProvider, SandboxManifestApplier {
        private final SandboxSessionStateEnvelope envelope;
        final List<Manifest> applied = new ArrayList<>();

        ApplierSession(Manifest manifest) {
            Map<String, Object> record = new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
            this.envelope = SandboxSessionStateEnvelope.of("stub", record, Map.of());
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            return envelope;
        }

        @Override
        public Manifest applyManifest(Manifest delta, String runAs) {
            applied.add(delta);
            return delta;
        }
    }

    /** Session that can only materialise single entries. */
    private static final class MaterializingSession extends BaseSession
        implements SandboxSessionStateProvider, SandboxEntryMaterializer {
        private final SandboxSessionStateEnvelope envelope;
        final List<String> materialized = new ArrayList<>();

        MaterializingSession(Manifest manifest) {
            Map<String, Object> record = new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
            this.envelope = SandboxSessionStateEnvelope.of("stub", record, Map.of());
        }

        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            return envelope;
        }

        @Override
        public void materializeEntry(String path, Entry entry) {
            materialized.add(path);
        }
    }

    /** Session that can describe its state but holds no update hooks. */
    private static class StateOnlySession extends BaseSession implements SandboxSessionStateProvider {
        @Override
        public SandboxSessionStateEnvelope stateEnvelope() {
            Map<String, Object> record = new LinkedHashMap<>(
                ManifestRecords.serialize(empty()).record());
            return SandboxSessionStateEnvelope.of("stub", record, Map.of());
        }
    }

    private static Manifest empty() {
        return Manifest.builder().root("/workspace").build();
    }

    private static Manifest withEntry(String path, String content) {
        return Manifest.builder().root("/workspace")
            .putEntry(path, FileEntry.of(content)).build();
    }

    @Test
    void anAdditiveEntryIsAppliedThroughTheSessionHook() {
        ApplierSession session = new ApplierSession(empty());

        Manifest committed = SessionManifestHost.apply(session, withEntry("notes.txt", "hello"), null)
            .join();

        assertEquals(1, session.applied.size(), "the provider is told about the delta");
        assertTrue(session.applied.get(0).entries().containsKey("notes.txt"),
            "only the added path is sent, not the whole topology");
        assertTrue(committed.entries().containsKey("notes.txt"));
    }

    private static UserError userErrorFrom(Runnable action) {
        CompletionException wrapped = assertThrows(CompletionException.class, action::run);
        assertTrue(wrapped.getCause() instanceof UserError, wrapped.getCause().toString());
        return (UserError) wrapped.getCause();
    }

    @Test
    void aRootChangeIsRefused() {
        ApplierSession session = new ApplierSession(empty());
        Manifest target = Manifest.builder().root("/elsewhere").build();

        UserError refused = userErrorFrom(() -> SessionManifestHost.apply(session, target, null).join());

        assertTrue(refused.getMessage().contains("cannot change manifest.root"),
            "a running session keeps its root; the caller must recreate it");
        assertTrue(session.applied.isEmpty(), "nothing reaches the provider");
    }

    @Test
    void aSessionThatCanOnlyMaterialiseStillGetsTheEntry() {
        MaterializingSession session = new MaterializingSession(empty());

        Manifest committed = SessionManifestHost.apply(session, withEntry("notes.txt", "hello"), "sandbox")
            .join();

        assertEquals(List.of("notes.txt"), session.materialized);
        assertTrue(committed.entries().containsKey("notes.txt"));
    }

    @Test
    void aSessionWithNeitherHookCannotTakeEntries() {
        BaseSession plain = new StateOnlySession();

        UserError refused = userErrorFrom(
            () -> SessionManifestHost.apply(plain, withEntry("notes.txt", "hello"), null).join());

        assertTrue(refused.getMessage().contains(
            "must support applyManifest() or materializeEntry()"));
    }

    @Test
    void aSessionThatCannotDescribeItsStateCannotBeUpdated() {
        BaseSession plain = new BaseSession();

        UserError refused = assertThrows(UserError.class,
            () -> SessionManifestHost.of(plain).currentManifest());

        assertTrue(refused.getMessage().contains("must expose their state"));
    }

    @Test
    void anAlreadySatisfiedTargetSendsNoDelta() {
        ApplierSession session = new ApplierSession(withEntry("notes.txt", "hello"));

        Manifest committed = SessionManifestHost.apply(session, withEntry("notes.txt", "hello"), null)
            .join();

        assertTrue(session.applied.isEmpty(), "an empty delta is not sent to the provider");
        assertTrue(committed.entries().containsKey("notes.txt"));
    }

}
