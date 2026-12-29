package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Path-grant rebind: host paths are runtime authority and may only come from the trusted manifest. */
class PathGrantRebindTest {

    private static Manifest manifestWithoutHostPaths() {
        return Manifest.builder()
            .root("/workspace")
            .extraPathGrants(List.of(
                SandboxPathGrantInit.builder("/opt/lib").readOnly(true).build()))
            .build();
    }

    private static Manifest trustedWithHostPaths() {
        return Manifest.builder()
            .root("/workspace")
            .extraPathGrants(List.of(
                SandboxPathGrantInit.builder("/opt/lib").hostPath("/host/lib").readOnly(true).build()))
            .build();
    }

    @Test
    void hostPathsComeFromTheTrustedManifest() {
        PathGrantRebind.Result result = PathGrantRebind.rebind(manifestWithoutHostPaths(),
            trustedWithHostPaths(), false, false, Set.of("/opt/lib"));

        assertEquals("/host/lib", result.manifest().extraPathGrants().get(0).hostPath());
        assertTrue(result.unresolvedHostPathPaths().isEmpty());
    }

    @Test
    void unresolvedPathsRemainUnresolvedAndCanBeRejected() {
        PathGrantRebind.Result result = PathGrantRebind.rebind(manifestWithoutHostPaths(),
            manifestWithoutHostPaths(), false, false, Set.of("/opt/lib"));

        assertEquals(List.of("/opt/lib"), result.unresolvedHostPathPaths());
        UserError error = assertThrows(UserError.class,
            () -> PathGrantRebind.assertHostPathGrantsRebound(Set.copyOf(result.unresolvedHostPathPaths())));
        assertTrue(error.getMessage().contains("requires trusted hostPath values"), error.getMessage());
        PathGrantRebind.assertHostPathGrantsRebound(Set.of());
    }

    @Test
    void grantsMissingFromTheTrustedManifestAreRejected() {
        Manifest persisted = Manifest.builder()
            .root("/workspace")
            .extraPathGrants(List.of(
                SandboxPathGrantInit.builder("/opt/lib").readOnly(true).build(),
                SandboxPathGrantInit.builder("/opt/extra").build()))
            .build();

        UserError error = assertThrows(UserError.class,
            () -> PathGrantRebind.rebind(persisted, trustedWithHostPaths(), false, false, Set.of()));
        assertTrue(error.getMessage().contains("/opt/extra"), error.getMessage());
    }

    @Test
    void replacingWithTheTrustedGrantSetDropsTheRedactionNote() {
        PathGrantRebind.Result result = PathGrantRebind.rebind(manifestWithoutHostPaths(),
            trustedWithHostPaths(), false, true, Set.of("/opt/lib"));

        assertEquals("/host/lib", result.manifest().extraPathGrants().get(0).hostPath());
        assertTrue(result.unresolvedHostPathPaths().isEmpty());
    }

    @Test
    void replacingWithTheTrustedManifestKeepsItsCredentialsAndProvenance() {
        Manifest persisted = manifestWithoutHostPaths();
        Manifest trusted = trustedWithHostPaths();

        PathGrantRebind.Result result = PathGrantRebind.rebind(persisted, trusted, true, false,
            Set.of("/opt/lib"));

        assertEquals(trusted.root(), result.manifest().root());
        assertTrue(result.unresolvedHostPathPaths().isEmpty());
        assertFalse(result.manifest() == trusted, "the trusted manifest must be cloned, not adopted");
    }

    @Test
    void persistedGrantsWithoutATrustedManifestAreRejected() {
        // Same rule as TS: a persisted grant that the current manifest does not define cannot be
        // resumed, because the host side of the grant would be unknown.
        UserError error = assertThrows(UserError.class,
            () -> PathGrantRebind.rebind(manifestWithoutHostPaths(), null, false, false, Set.of()));
        assertTrue(error.getMessage().contains("/opt/lib"), error.getMessage());
    }

    @Test
    void noGrantsAtAllNeedsNoTrustedManifest() {
        Manifest empty = Manifest.builder().root("/workspace").build();

        PathGrantRebind.Result result = PathGrantRebind.rebind(empty, null, false, false, Set.of());

        assertTrue(result.manifest().extraPathGrants().isEmpty());
        assertTrue(result.unresolvedHostPathPaths().isEmpty());
    }
}
