package io.agenticbox.sandbox.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** User/group normalization and group member persistence, mirroring sandbox/users.ts. */
class SandboxMembershipTest {

    @Test
    void userNamesAreTrimmed() {
        assertEquals("alice", SandboxMembership.normalizeUser("  alice  ").name());
        assertEquals("alice", SandboxMembership.normalizeUser(new SandboxUser(" alice ", 1000, 1000,
            "human")).name());
    }

    @Test
    void blankUserNamesAreRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> SandboxMembership.normalizeUser("   "));
        assertEquals("Sandbox user name must be non-empty.", error.getMessage());
        assertThrows(IllegalArgumentException.class, () -> SandboxMembership.normalizeUser((String) null));
    }

    @Test
    void normalizingAUserKeepsUidGidAndDescription() {
        SandboxUser normalized = SandboxMembership.normalizeUser(new SandboxUser(" bob ", 2000, 3000,
            "service"));

        assertEquals("bob", normalized.name());
        assertEquals(2000, normalized.uid());
        assertEquals(3000, normalized.gid());
        assertEquals("service", normalized.description());
    }

    @Test
    void groupMembersAreNormalizedOnlyWhenDeclared() {
        SandboxGroup withMembers = SandboxMembership.normalizeGroup(new SandboxGroup(" team ", null,
            null, List.of(new SandboxUser(" alice ", null, null, null))));

        assertEquals("team", withMembers.name());
        assertEquals(List.of("alice"),
            withMembers.users().stream().map(SandboxUser::name).toList());

        SandboxGroup withoutMembers = SandboxMembership.normalizeGroup(new SandboxGroup("team", 42, null));
        assertNull(withoutMembers.users(), "an undeclared member list must stay absent");
        assertEquals(42, withoutMembers.gid());
    }

    @Test
    void declaresMembersDistinguishesEmptyFromAbsent() {
        assertTrue(SandboxMembership.declaresMembers(new SandboxGroup("g", null, null, List.of())));
        assertTrue(!SandboxMembership.declaresMembers(new SandboxGroup("g", null, null)));
        assertTrue(!SandboxMembership.declaresMembers(null));
    }

    @Test
    void blankGroupNamesAreRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> SandboxMembership.normalizeGroup(new SandboxGroup("  ", null, null)));
        assertEquals("Sandbox group name must be non-empty.", error.getMessage());
    }

    @Test
    void groupMembersSurvivePersistence() {
        Manifest manifest = Manifest.builder()
            .root("/workspace")
            .groups(List.of(new SandboxGroup("team", null, "shared", List.of(
                new SandboxUser("alice", null, null, null),
                new SandboxUser("bob", null, null, null)))))
            .build();

        ManifestRecords.SerializedManifest serialized = ManifestRecords.serialize(manifest);
        Manifest restored = ManifestRecords.deserialize(serialized.record());

        SandboxGroup group = restored.groups().get(0);
        assertEquals("team", group.name());
        assertEquals("shared", group.description());
        assertEquals(List.of("alice", "bob"),
            group.users().stream().map(SandboxUser::name).toList());
    }

    @Test
    void groupsWithoutMembersRoundTripWithoutAnEmptyList() {
        Manifest manifest = Manifest.builder()
            .root("/workspace")
            .groups(List.of(new SandboxGroup("team", null, null)))
            .build();

        Map<String, Object> record = ManifestRecords.serialize(manifest).record();
        Object groups = record.get("groups");
        assertTrue(groups instanceof List, String.valueOf(groups));
        Map<?, ?> first = (Map<?, ?>) ((List<?>) groups).get(0);
        assertTrue(!first.containsKey("users"), first.toString());

        assertNull(ManifestRecords.deserialize(record).groups().get(0).users());
    }
}
