package io.agenticbox.sandbox.docker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Launch planning: labels, mount arguments, and argv assembly without a daemon. */
class DockerLaunchPlanTest {

    private static DockerSandboxClientOptions options() {
        return DockerSandboxClientOptions.builder()
            .image("alpine:3.20")
            .exposedPorts(List.of(8080))
            .build();
    }

    private static Manifest manifestWithLocalDir() {
        return Manifest.builder()
            .root("/workspace")
            .putEntry("data", LocalDirEntry.of("/host/data"))
            .build();
    }

    @Test
    void labelsCarryOwnershipIdentityAndFingerprint() {
        DockerLaunchPlan plan = DockerLaunchPlan.plan(options(), "sandbox-1", "/host/ws",
            manifestWithLocalDir(), List.of());

        assertEquals("true", plan.labels().get(DockerLabels.OWNERSHIP_LABEL));
        assertTrue(plan.labels().containsKey(DockerLabels.SESSION_IDENTITY_LABEL));
        assertTrue(plan.labels().containsKey(DockerLabels.MOUNT_AUTHORITY_FINGERPRINT_LABEL));
        assertEquals(16, plan.sessionIdentity().length());
        assertEquals(plan.labels().get(DockerLabels.MOUNT_AUTHORITY_FINGERPRINT_LABEL),
            plan.mountAuthorityFingerprint());
    }

    @Test
    void theSameInputsProduceTheSameFingerprintAndADifferentWorkspaceChangesIt() {
        DockerLaunchPlan first = DockerLaunchPlan.plan(options(), "a", "/host/ws",
            manifestWithLocalDir(), List.of());
        DockerLaunchPlan again = DockerLaunchPlan.plan(options(), "b", "/host/ws",
            manifestWithLocalDir(), List.of());
        DockerLaunchPlan other = DockerLaunchPlan.plan(options(), "c", "/host/ws2",
            manifestWithLocalDir(), List.of());

        assertEquals(first.mountAuthorityFingerprint(), again.mountAuthorityFingerprint());
        assertNotEquals(first.mountAuthorityFingerprint(), other.mountAuthorityFingerprint());
    }

    @Test
    void localDirEntriesBecomeBindMountsUnderTheRoot() {
        DockerLaunchPlan plan = DockerLaunchPlan.plan(options(), "sandbox", "/host/ws",
            manifestWithLocalDir(), List.of());

        assertTrue(plan.mountArguments().contains("--mount"));
        assertTrue(plan.mountArguments().stream()
            .anyMatch(arg -> arg.contains("source=/host/data") && arg.contains("target=/workspace/data")),
            String.valueOf(plan.mountArguments()));
    }

    @Test
    void pathGrantsBecomeBindMountsAndDuplicatesAreRejected() {
        SandboxPathGrant mounted = new SandboxPathGrant("/opt/lib", "/host/lib", true, "");
        DockerLaunchPlan plan = DockerLaunchPlan.plan(options(), "sandbox", "/host/ws", null,
            List.of(mounted));

        assertTrue(plan.mountArguments().stream()
            .anyMatch(arg -> arg.contains("source=/host/lib") && arg.contains("target=/opt/lib")
                && arg.contains("readonly")));

        SandboxPathGrant duplicate = new SandboxPathGrant("/opt/lib/", "/host/other", false, "");
        assertThrows(io.agenticbox.sandbox.error.SandboxMountConfigError.class,
            () -> DockerLaunchPlan.plan(options(), "sandbox", "/host/ws", null,
                List.of(mounted, duplicate)));
    }

    @Test
    void localBindStrategyMountsAreMaterialized() {
        MountEntry bind = new MountEntry(EntryCommon.empty(), "/host/cache", "/cache", true,
            new MountStrategy("local_bind", Map.of()), "local", Map.of(), Map.of());
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("cache", bind).build();

        DockerLaunchPlan plan = DockerLaunchPlan.plan(options(), "sandbox", "/host/ws", manifest,
            List.of());

        assertTrue(plan.mountArguments().stream()
            .anyMatch(arg -> arg.contains("source=/host/cache") && arg.contains("target=/cache")
                && arg.contains("readonly")), String.valueOf(plan.mountArguments()));
    }

    @Test
    void inContainerMountsContributeNoDockerArgument() {
        MountEntry inContainer = new MountEntry(EntryCommon.empty(), "s3://bucket", "/data", false,
            new MountStrategy("in_container", Map.of()), "s3", Map.of(), Map.of());
        Manifest manifest = Manifest.builder().root("/workspace").putEntry("data", inContainer).build();

        DockerLaunchPlan plan = DockerLaunchPlan.plan(options(), "sandbox", "/host/ws", manifest,
            List.of());

        assertTrue(plan.mountArguments().isEmpty(), String.valueOf(plan.mountArguments()));
    }

    @Test
    void argvKeepsTheWorkspaceBindFirstAndCarriesLabelsAndPorts() {
        DockerLaunchPlan plan = DockerLaunchPlan.plan(options(), "sandbox-9", "/host/ws",
            manifestWithLocalDir(), List.of());

        List<String> argv = plan.argv();
        assertEquals("run", argv.get(0));
        assertEquals("-d", argv.get(1));
        assertEquals("--name", argv.get(2));
        assertEquals("sandbox-9", argv.get(3));

        int workspaceBind = argv.indexOf("-v");
        int firstMount = argv.indexOf("--mount");
        assertTrue(workspaceBind >= 0 && firstMount > workspaceBind,
            "workspace bind must precede manifest mounts: " + argv);
        assertEquals("/host/ws:/workspace", argv.get(workspaceBind + 1));
        assertTrue(argv.contains("127.0.0.1::8080"));
        assertTrue(argv.contains("--label"));
        assertTrue(argv.contains(DockerLabels.OWNERSHIP_LABEL + "=true"));
        assertEquals("alpine:3.20", argv.get(argv.size() - 4));
    }

    @Test
    void reservedUserLabelsAreRejected() {
        DockerSandboxClientOptions options = DockerSandboxClientOptions.builder()
            .labels(Map.of(DockerLabels.OWNERSHIP_LABEL, "mine"))
            .build();

        assertThrows(UserError.class,
            () -> DockerLaunchPlan.plan(options, "sandbox", "/host/ws", null, List.of()));
    }

    @Test
    void emptyManifestPlansCleanly() {
        DockerLaunchPlan plan = DockerLaunchPlan.plan(DockerSandboxClientOptions.builder().build(),
            "sandbox", "/host/ws", null, null);

        assertTrue(plan.mountArguments().isEmpty());
        assertFalse(plan.argv().contains("--mount"));
    }
}
