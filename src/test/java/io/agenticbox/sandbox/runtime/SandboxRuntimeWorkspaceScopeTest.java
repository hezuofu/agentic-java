package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.error.SandboxWorkspaceRootNotFoundError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Mirrors {@code ensureWorkspaceScopeAccessible} in runtime/manager.ts: the configured cwd is the
 * directory probed in the session, and the manifest root is only the JVM's stand-in when no cwd is
 * configured.
 */
class SandboxRuntimeWorkspaceScopeTest {

    /** A session that only reports the paths it was told exist, and records the probes. */
    private static final class DirectorySession implements SandboxSession {
        private final Set<String> directories;
        final List<String> probes = new ArrayList<>();

        DirectorySession(Set<String> directories) {
            this.directories = directories;
        }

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
            probes.add(path);
            return directories.contains(path);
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

    private static final class SessionClient implements SandboxClient {
        private final SandboxSession session;

        SessionClient(SandboxSession session) {
            this.session = session;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            return session;
        }
    }

    /** A capability whose only job is to carry a workspace scope. */
    private static final class ScopedCapability extends Capability {
        @Override
        public String type() {
            return "scoped";
        }

        @Override
        public Capability copy() {
            return super.copy();
        }

        @Override
        protected void copyConfigurationInto(Capability source) {
            // nothing to copy
        }
    }

    private static List<SandboxCapability> capabilitiesAt(String cwd) {
        ScopedCapability capability =
            (ScopedCapability) new ScopedCapability().bindWorkspaceScope(SandboxWorkspaceScope.fromCwd(cwd));
        return List.of(SandboxCapabilities.of(capability));
    }

    @Test
    void theConfiguredCwdIsTheDirectoryThatGetsProbed() {
        DirectorySession session = new DirectorySession(Set.of("/workspace/src"));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new SessionClient(session));

        manager.prepareAgent("writer", Manifest.create(), null, capabilitiesAt("src"), List.of());

        assertEquals(List.of("/workspace/src"), session.probes,
            "a configured cwd is checked instead of the manifest root");
    }

    @Test
    void aMissingConfiguredCwdFailsPreparation() {
        DirectorySession session = new DirectorySession(Set.of("/workspace"));
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new SessionClient(session));

        UserError error = assertThrows(UserError.class, () ->
            manager.prepareAgent("writer", Manifest.create(), null, capabilitiesAt("src"), List.of()));

        assertTrue(error.getMessage().contains("/workspace/src"), error.getMessage());
        assertTrue(error.getMessage().contains("does not exist or is not accessible"), error.getMessage());
    }

    @Test
    void withoutAConfiguredCwdTheManifestRootIsTheStandIn() {
        DirectorySession session = new DirectorySession(Set.of());
        SandboxRuntimeManager manager = new SandboxRuntimeManager(new SessionClient(session));

        assertThrows(SandboxWorkspaceRootNotFoundError.class, () ->
            manager.prepareAgent("writer", Manifest.create(), null, List.of(), List.of()));

        assertEquals(List.of("/workspace"), session.probes);
    }
}
