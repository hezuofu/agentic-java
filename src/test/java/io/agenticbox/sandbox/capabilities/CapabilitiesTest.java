package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError;
import org.junit.jupiter.api.Test;

class CapabilitiesTest {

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
