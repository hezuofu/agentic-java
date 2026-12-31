package io.agenticbox.sandbox.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Ports the optional-field semantics of {@code MemoryReadConfig}. */
class SandboxMemoryReadConfigTest {

    @Test
    void unsetFieldsFallBackToTheCallerDefault() {
        SandboxMemoryReadConfig config = SandboxMemoryReadConfig.DEFAULT;
        assertTrue(config.enabledOrDefault(true));
        assertFalse(config.enabledOrDefault(false));
        assertFalse(config.liveUpdateOrDefault(false));
    }

    @Test
    void explicitFalseIsNotTheSameAsUnset() {
        SandboxMemoryReadConfig config = SandboxMemoryReadConfig.of(false, null);
        assertFalse(config.enabledOrDefault(true));
        assertTrue(config.liveUpdateOrDefault(true));
    }

    @Test
    void explicitTrueIsKept() {
        SandboxMemoryReadConfig config = SandboxMemoryReadConfig.of(true, true);
        assertTrue(config.enabledOrDefault(false));
        assertTrue(config.liveUpdateOrDefault(false));
        assertEquals(Boolean.TRUE, config.enabled());
    }
}
