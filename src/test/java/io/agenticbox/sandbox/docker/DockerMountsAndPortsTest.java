package io.agenticbox.sandbox.docker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxExposedPortUnavailableError;
import io.agenticbox.sandbox.error.SandboxMountConfigError;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import java.util.List;
import org.junit.jupiter.api.Test;

class DockerMountsAndPortsTest {

    @Test
    void bindMountUsesMountSyntaxAndReadonlyFlag() {
        assertEquals(
            List.of("--mount", "type=bind,source=/host/data,target=/data"),
            DockerMounts.bind("/host/data", "/data", false)
        );
        assertEquals(
            List.of("--mount", "type=bind,source=/host/data,target=/data,readonly"),
            DockerMounts.bind("/host/data", "/data", true)
        );
    }

    @Test
    void volumeMountUsesNamedSource() {
        assertEquals(
            List.of("--mount", "type=volume,source=cache-vol,target=/cache,readonly"),
            DockerMounts.volume("cache-vol", "/cache", true)
        );
    }

    @Test
    void pathGrantsWithoutHostPathContributeNoArgs() {
        List<SandboxPathGrant> grants = List.of(
            new SandboxPathGrant("/local", "", false, ""),
            new SandboxPathGrant("/data", "/host/data", true, "shared data")
        );

        assertEquals(
            List.of("--mount", "type=bind,source=/host/data,target=/data,readonly"),
            DockerMounts.fromPathGrants(grants)
        );
    }

    @Test
    void duplicateGrantTargetsAreRejected() {
        List<SandboxPathGrant> grants = List.of(
            new SandboxPathGrant("/data", "/host/a", false, ""),
            new SandboxPathGrant("/data/", "/host/b", false, "")
        );

        SandboxMountConfigError error = assertThrows(
            SandboxMountConfigError.class,
            () -> DockerMounts.fromPathGrants(grants)
        );
        assertTrue(error.getMessage().contains("duplicate"));
    }

    @Test
    void targetsMustBeAbsoluteAndFreeOfParentSegments() {
        assertThrows(SandboxMountConfigError.class, () -> DockerMounts.bind("/host", "data", false));
        assertThrows(SandboxMountConfigError.class, () -> DockerMounts.bind("/host", "/data/../etc", false));
        assertThrows(SandboxMountConfigError.class, () -> DockerMounts.bind("  ", "/data", false));
        assertThrows(SandboxMountConfigError.class, () -> DockerMounts.bind("/host", "/", false));
    }

    @Test
    void inContainerStrategyIsNotTranslatedToADockerMount() {
        assertTrue(DockerMounts.isInContainer("in_container"));
        assertFalse(DockerMounts.isInContainer("docker_volume"));
    }

    @Test
    void hostPortParsingHandlesIpv4AndIpv6Bindings() {
        assertEquals(49153, DockerPorts.parseHostPort("127.0.0.1:49153\n"));
        assertEquals(32768, DockerPorts.parseHostPort("0.0.0.0:32768"));
        assertEquals(32769, DockerPorts.parseHostPort(":::32769"));
        assertEquals(8080, DockerPorts.parseHostPort("  [::]:8080  \n"));
    }

    @Test
    void hostPortParsingRejectsMissingOrInvalidBindings() {
        assertThrows(SandboxExposedPortUnavailableError.class, () -> DockerPorts.parseHostPort(null));
        assertThrows(SandboxExposedPortUnavailableError.class, () -> DockerPorts.parseHostPort("   "));
        assertThrows(SandboxExposedPortUnavailableError.class, () -> DockerPorts.parseHostPort("127.0.0.1:"));
        assertThrows(SandboxExposedPortUnavailableError.class, () -> DockerPorts.parseHostPort("127.0.0.1:abc"));
        assertThrows(SandboxExposedPortUnavailableError.class, () -> DockerPorts.parseHostPort("127.0.0.1:70000"));
    }

    @Test
    void publishSpecBindsLoopbackAndLetsDockerPickTheHostPort() {
        assertEquals("127.0.0.1::8080", DockerPorts.publishSpec(8080));
        assertThrows(SandboxExposedPortUnavailableError.class, () -> DockerPorts.publishSpec(0));
        assertThrows(SandboxExposedPortUnavailableError.class, () -> DockerPorts.publishSpec(70000));
    }
}
