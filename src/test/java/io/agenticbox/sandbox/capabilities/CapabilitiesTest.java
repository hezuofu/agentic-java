package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError;
import java.util.List;
import org.junit.jupiter.api.Test;

class CapabilitiesTest {

    @Test
    void defaultSetIsFilesystemShellCompactionInOrder() {
        List<Capability> defaults = Capabilities.defaultCapabilities();
        assertEquals(3, defaults.size());
        assertEquals("filesystem", defaults.get(0).type());
        assertEquals("shell", defaults.get(1).type());
        assertEquals("compaction", defaults.get(2).type());
    }

    @Test
    void eachCallReturnsFreshInstances() {
        List<Capability> first = Capabilities.defaultCapabilities();
        List<Capability> second = Capabilities.defaultCapabilities();
        for (int i = 0; i < first.size(); i++) {
            assertNotSame(first.get(i), second.get(i));
        }
    }

    @Test
    void jvmNeverClaimsPty() {
        SandboxCapabilities capabilities = SandboxCapabilities.probe();
        assertFalse(capabilities.pty());
    }

    @Test
    void requirePtyThrowsExplicitUnsupported() {
        assertThrows(SandboxUnsupportedFeatureError.class, CapabilityChecker::requirePty);
    }

    @Test
    void requireDockerThrowsWhenUnavailable() {
        SandboxCapabilities capabilities = SandboxCapabilities.probe();
        if (!capabilities.docker()) {
            assertThrows(SandboxUnsupportedFeatureError.class,
                    () -> CapabilityChecker.requireDocker(capabilities));
        }
    }
}
