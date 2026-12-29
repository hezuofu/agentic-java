package io.agenticbox.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;

class JvmPlatformTest {
    @Test
    void reportsHostAndStableDirectories() {
        var platform = JvmPlatform.create();
        assertEquals("jvm", platform.name());
        assertNotNull(platform.workingDirectory());
        assertNotNull(platform.temporaryDirectory());
        assertEquals(platform.isWindows(),
            System.getProperty("os.name").toLowerCase().contains("win"));
        assertEquals(System.getenv("PATH"), platform.getenv("PATH"));
    }

    @Test
    void windowsDoesNotClaimPosixPermissions() {
        var platform = JvmPlatform.create();
        assertEquals(!platform.isWindows(), platform.capabilities().posixPermissions());
        assertEquals(!platform.isWindows(), platform.capabilities().signals());
    }
}
