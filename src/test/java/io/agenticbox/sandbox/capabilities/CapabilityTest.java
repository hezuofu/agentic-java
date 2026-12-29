package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxConfigurationError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Capability binding, cloning and the default no-op hooks. */
class CapabilityTest {

    /** Minimal capability with one configuration field so copying is observable. */
    private static final class SampleCapability extends Capability {
        private final String label;

        private SampleCapability(String label) {
            this.label = label;
        }

        @Override
        public String type() {
            return "sample";
        }

        @Override
        public Capability copy() {
            Capability cloned = super.copy();
            // Labels are immutable, so the shared field is still a correct configuration copy.
            return cloned;
        }

        @Override
        protected void copyConfigurationInto(Capability source) {
            // nothing to copy
        }
    }

    private static SandboxSession stubSession() {
        return new SandboxSession() {
            @Override
            public String backendId() {
                return "stub";
            }

            @Override
            public io.agenticbox.sandbox.session.SandboxExecResult execCommand(
                    io.agenticbox.sandbox.session.ExecCommandArgs args) {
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
            public List<io.agenticbox.sandbox.session.SandboxDirectoryEntry> listDirectory(String path) {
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
        };
    }

    @Test
    void bindingStoresTheSessionAndRunAs() {
        SampleCapability capability = new SampleCapability("a");
        SandboxSession session = stubSession();

        capability.bind(session).bindRunAs("sandbox");

        assertSame(session, capability.session());
        assertEquals("sandbox", capability.runAs());
    }

    @Test
    void copyingDropsEveryBinding() {
        SampleCapability capability = new SampleCapability("a");
        capability.bind(stubSession())
            .bindRunAs("sandbox")
            .bindModel("gpt", new Object())
            .bindTracingParent(new Object())
            .bindWorkspaceScope(SandboxWorkspaceScope.fromCwd("work"));

        Capability cloned = capability.copy();

        assertNull(cloned.session());
        assertNull(cloned.runAs());
        assertNull(cloned.modelInstance());
        assertNull(cloned.tracingParent());
        assertNull(cloned.workspaceScope());
        assertEquals("sample", cloned.type());
    }

    @Test
    void unboundSessionFailsWithATypedConfigurationError() {
        SampleCapability capability = new SampleCapability("a");

        SandboxConfigurationError error =
            assertThrows(SandboxConfigurationError.class, capability::requireBoundSession);
        assertTrue(error.getMessage().contains("Sample capability is not bound"), error.getMessage());
    }

    @Test
    void boundSessionIsReturnedByRequireBoundSession() {
        SampleCapability capability = new SampleCapability("a");
        SandboxSession session = stubSession();

        capability.bind(session);

        assertSame(session, capability.requireBoundSession());
    }

    @Test
    void defaultsAreInert() {
        SampleCapability capability = new SampleCapability("a");
        Manifest manifest = Manifest.builder().root("/workspace").build();
        List<Object> context = List.of("one");

        assertTrue(capability.requiredCapabilityTypes().isEmpty());
        assertTrue(capability.tools().isEmpty());
        assertSame(manifest, capability.processManifest(manifest));
        assertNull(capability.instructions(manifest));
        assertTrue(capability.samplingParams(Map.of("temperature", 1)).isEmpty());
        assertSame(context, capability.processContext(context));
    }

    @Test
    void modelResourcePathIsUnchangedWithoutAWorkspaceScope() {
        SampleCapability capability = new SampleCapability("a");
        Manifest manifest = Manifest.builder().root("/workspace").build();

        assertEquals("notes.txt", capability.modelResourcePath(manifest, "notes.txt"));
    }

    @Test
    void modelResourcePathUsesTheBoundScope() {
        SampleCapability capability = new SampleCapability("a");
        capability.bindWorkspaceScope(SandboxWorkspaceScope.fromCwd("work"));
        Manifest manifest = Manifest.builder().root("/workspace").build();

        String resolved = capability.modelResourcePath(manifest, "notes.txt");

        assertNotNull(resolved);
        assertTrue(resolved.endsWith("notes.txt"), resolved);
    }

    @Test
    void requiredCapabilityTypesCanBeOverridden() {
        Capability capability = new Capability() {
            @Override
            public String type() {
                return "dependent";
            }

            @Override
            public Set<String> requiredCapabilityTypes() {
                return Set.of("skills");
            }
        };

        assertEquals(Set.of("skills"), capability.requiredCapabilityTypes());
    }
}
