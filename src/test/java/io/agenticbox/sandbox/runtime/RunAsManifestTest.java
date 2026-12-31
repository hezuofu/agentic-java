package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.SandboxGroup;
import io.agenticbox.sandbox.manifest.SandboxUser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports {@code sandbox/runtime/runAsManifest.ts}. */
class RunAsManifestTest {

    @Test
    void runAsNameHandlesStringsUsersAndNull() {
        assertNull(RunAsManifest.sandboxRunAsName(null));
        assertEquals("dev", RunAsManifest.sandboxRunAsName("  dev "));
        assertEquals("", RunAsManifest.sandboxRunAsName("   "));
        assertEquals("root", RunAsManifest.sandboxRunAsName(SandboxUser.builder("root").build()));
        assertThrows(IllegalArgumentException.class, () -> RunAsManifest.sandboxRunAsName(42));
    }

    @Test
    void emptySelectorReturnsTheSameManifest() {
        Manifest manifest = Manifest.builder().build();
        assertSame(manifest, RunAsManifest.manifestWithRunAsUser(manifest, null));
        assertSame(manifest, RunAsManifest.manifestWithRunAsUser(manifest, "   "));
    }

    @Test
    void existingUserIsNotDuplicated() {
        Manifest manifest = Manifest.builder()
                .users(List.of(SandboxUser.builder("dev").build()))
                .build();
        assertSame(manifest, RunAsManifest.manifestWithRunAsUser(manifest, "dev"));
        assertTrue(RunAsManifest.manifestHasUser(manifest, "dev"));
    }

    @Test
    void groupMembersCountAsExistingUsers() {
        Manifest manifest = Manifest.builder()
                .groups(List.of(SandboxGroup.builder("staff")
                        .users(List.of(SandboxUser.builder("ops").build()))
                        .build()))
                .build();
        assertTrue(RunAsManifest.manifestHasUser(manifest, "ops"));
        assertSame(manifest, RunAsManifest.manifestWithRunAsUser(manifest, "ops"));
        assertFalse(RunAsManifest.manifestHasUser(manifest, "nobody"));
    }

    @Test
    void newUserIsAppendedAndEntriesSurvive() {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("notes", DirEntry.of(Map.of()))
                .users(List.of(SandboxUser.builder("dev").build()))
                .build();

        Manifest updated = RunAsManifest.manifestWithRunAsUser(manifest, "runner");
        assertEquals(2, updated.users().size());
        assertEquals("runner", updated.users().get(1).name());
        assertEquals("/workspace", updated.root());
        assertEquals(manifest.entries(), updated.entries());
        assertEquals(manifest.version(), updated.version());
        // The original manifest is untouched.
        assertEquals(1, manifest.users().size());
    }

    @Test
    void userObjectSelectorsUseTheirName() {
        Manifest manifest = Manifest.builder().build();
        SandboxUser user = SandboxUser.builder("alice").uid(1000).build();
        Manifest updated = RunAsManifest.manifestWithRunAsUser(manifest, user);
        assertEquals(1, updated.users().size());
        // Only the name is copied, mirroring the reference's `{ name: runAsName }`.
        assertEquals("alice", updated.users().get(0).name());
        assertNull(updated.users().get(0).uid());
    }
}
