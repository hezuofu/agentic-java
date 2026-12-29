package io.agenticbox.sandbox.permissions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PermissionsTest {

    @Test
    void parsesNumericMode() {
        Permissions permissions = Permissions.fromMode(0755);
        assertEquals(7, permissions.owner());
        assertEquals(5, permissions.group());
        assertEquals(5, permissions.other());
        assertFalse(permissions.directory());
        assertFalse(permissions.sticky());
        assertEquals(0755, permissions.toMode());
    }

    @Test
    void parsesStringMode() {
        Permissions permissions = Permissions.fromString("-rwxr-xr-x");
        assertEquals(7, permissions.owner());
        assertEquals(5, permissions.group());
        assertEquals(5, permissions.other());
        assertEquals("-rwxr-xr-x", permissions.toString());
    }

    @Test
    void detectsDirectoryAndSticky() {
        Permissions permissions = Permissions.fromString("drwxrwxrwt");
        assertTrue(permissions.directory());
        assertTrue(permissions.sticky());
        assertEquals("drwxrwxrwt", permissions.toString());
    }

    @Test
    void defaultPermissionsAre0755() {
        Permissions defaults = Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS;
        assertEquals(7, defaults.owner());
        assertEquals(5, defaults.group());
        assertEquals(5, defaults.other());
    }

    @Test
    void rejectsInvalidBits() {
        assertThrows(IllegalArgumentException.class, () -> new Permissions(8, 0, 0));
    }
}
