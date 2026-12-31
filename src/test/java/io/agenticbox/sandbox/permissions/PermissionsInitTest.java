package io.agenticbox.sandbox.permissions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** PermissionsInit parsing and normalization, mirroring permissions.ts. */
class PermissionsInitTest {

    @Test
    void absentInitUsesTheTypeScriptDefaults() {
        var permissions = Permissions.fromInit(null);

        assertEquals(7, permissions.owner());
        assertEquals(0, permissions.group());
        assertEquals(0, permissions.other());
        assertFalse(permissions.directory());
        assertFalse(permissions.sticky());
        assertEquals(0700, permissions.toMode());
    }

    @Test
    void recordDefaultsMatchTheConstructorDefaults() {
        var permissions = Permissions.fromInit(Map.of());

        assertEquals(7, permissions.owner());
        assertEquals(0, permissions.group());
        assertEquals(0700, permissions.toMode());
    }

    @Test
    void existingInstancesPassThrough() {
        var permissions = Permissions.fromMode(0755);

        assertSame(permissions, Permissions.fromInit(permissions));
    }

    @Test
    void modesAndStringsParseWithoutLoss() {
        assertEquals(0755, Permissions.fromInit(0755).toMode());
        assertEquals("drwxrwxrwt", Permissions.fromInit(01777 | 040000).toString());
        assertEquals(01777, Permissions.fromString("-rwxrwxrwt").toMode());
    }

    @Test
    void recordFieldsAreValidated() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("owner", 6);
        raw.put("directory", true);
        assertEquals(0600 | 040000, Permissions.fromInit(raw).toMode(),
                "absent group/other fall back to 0, not to the owner bits");

        assertThrows(IllegalArgumentException.class,
                () -> Permissions.fromInit(Map.of("owner", 8)));
        assertThrows(IllegalArgumentException.class,
                () -> Permissions.fromInit(Map.of("group", 1.5)));
        assertThrows(IllegalArgumentException.class,
                () -> Permissions.fromInit(Map.of("sticky", "yes")));
        assertThrows(IllegalArgumentException.class, () -> Permissions.fromInit(true));
    }

    @Test
    void normalizationOmitsADisabledStickyBit() {
        var value = Permissions.normalize(Map.of("owner", 5, "sticky", false));

        assertEquals(5, value.owner());
        assertEquals(0, value.group());
        assertFalse(value.directory());
        assertNull(value.sticky());
        assertFalse(value.toJsonMap().containsKey("sticky"));
    }

    @Test
    void normalizationKeepsEnabledStickyAndDirectoryFlags() {
        var value = Permissions.normalize(Map.of("owner", 7, "sticky", true, "directory", true));

        assertTrue(value.stickyBit());
        assertTrue(value.directory());
        assertEquals(true, value.toJsonMap().get("sticky"));
        assertEquals(040000 | 01000 | 0700, value.toPermissions().toMode());
    }

    @Test
    void sandboxEntriesDefaultToTheSharedPermissions() {
        assertSame(Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS,
                Permissions.forSandboxEntry(null));
        assertEquals(0755, Permissions.forSandboxEntry(null).toMode());
        assertEquals(0644, Permissions.forSandboxEntry(Map.of("owner", 6, "group", 4, "other", 4))
                .toMode());
    }

    @Test
    void defaultPermissionsAreNormalized0755Files() {
        var value = Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS.normalized();

        assertEquals(7, value.owner());
        assertEquals(5, value.group());
        assertEquals(5, value.other());
        assertFalse(value.directory());
        assertNull(value.sticky());
    }
}
