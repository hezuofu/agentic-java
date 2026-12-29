package io.agenticbox.sandbox.pathgrants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PathGrantsTest {

    @Test
    void normalizesPathAndDefaults() {
        SandboxPathGrant grant = PathGrants.normalize(
                SandboxPathGrantInit.builder("/data").readOnly(true).description("grant").build());
        assertEquals("/data", grant.path());
        assertTrue(grant.readOnly());
        assertEquals("grant", grant.description());
        assertFalse(grant.hasHostPath());
    }

    @Test
    void rejectsParentSegments() {
        assertThrows(IllegalArgumentException.class,
                () -> PathGrants.normalize(SandboxPathGrantInit.builder("/a/../b").build()));
    }

    @Test
    void rejectsBackslashSeparators() {
        assertThrows(IllegalArgumentException.class,
                () -> PathGrants.normalize(SandboxPathGrantInit.builder("\\a").build()));
    }

    @Test
    void rejectsRelativeAndRoot() {
        assertThrows(IllegalArgumentException.class,
                () -> PathGrants.normalize(SandboxPathGrantInit.builder("data").build()));
        assertThrows(IllegalArgumentException.class,
                () -> PathGrants.normalize(SandboxPathGrantInit.builder("/").build()));
    }

    @Test
    void normalizesHostPath() {
        SandboxPathGrant grant = PathGrants.normalize(
                SandboxPathGrantInit.builder("/data").hostPath("/mnt/data").build());
        assertEquals("/mnt/data", grant.hostPath());
        assertTrue(grant.hasHostPath());
    }
}
