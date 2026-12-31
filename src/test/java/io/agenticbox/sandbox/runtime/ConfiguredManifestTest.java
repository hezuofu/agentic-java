package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.error.SandboxMountConfigError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Mirrors {@code resolveConfiguredManifest} in {@code runtime/manager.ts}. */
class ConfiguredManifestTest {

    private static Capability rewriting(String name, String value) {
        return new Capability() {
            @Override
            public String type() {
                return "test-" + name;
            }

            @Override
            public Manifest processManifest(Manifest manifest) {
                return manifest.toBuilder().putEnvironment(name, value).build();
            }
        };
    }

    @Test
    void configurationWinsOverTheAgentDefaultAndTheProvidedSession() {
        Manifest configured = Manifest.builder().root("/configured").build();
        Manifest agentDefault = Manifest.builder().root("/agent").build();
        Manifest provided = Manifest.builder().root("/provided").build();

        SandboxAgentPreparation.ConfiguredManifest resolved = SandboxAgentPreparation
            .resolveConfiguredManifest(configured, agentDefault, provided, null, List.of(), "stub");

        assertEquals("/configured", resolved.manifest().root());
        assertTrue(resolved.passToCreate(), "a configured manifest is not the default one");
    }

    @Test
    void theAgentDefaultIsUsedAndGainsTheRunAsUser() {
        Manifest agentDefault = Manifest.builder().root("/workspace").build();

        SandboxAgentPreparation.ConfiguredManifest resolved = SandboxAgentPreparation
            .resolveConfiguredManifest(null, agentDefault, null, "sandbox", List.of(), "stub");

        assertTrue(RunAsManifest.manifestHasUser(resolved.manifest(), "sandbox"),
            "commands will run as that user, so the manifest must describe it");
        assertTrue(resolved.passToCreate());
    }

    @Test
    void aProvidedSessionKeepsItsOwnManifestWithoutAnInjectedUser() {
        Manifest provided = Manifest.builder().root("/provided").build();

        SandboxAgentPreparation.ConfiguredManifest resolved = SandboxAgentPreparation
            .resolveConfiguredManifest(null, null, provided, "sandbox", List.of(), "stub");

        assertEquals("/provided", resolved.manifest().root());
        assertFalse(RunAsManifest.manifestHasUser(resolved.manifest(), "sandbox"),
            "the container is already running; inventing a user would describe one it does not have");
        assertTrue(resolved.passToCreate());
    }

    @Test
    void capabilitiesRewriteTheManifestInDefinitionOrder() {
        Manifest configured = Manifest.builder().root("/workspace").build();

        SandboxAgentPreparation.ConfiguredManifest resolved = SandboxAgentPreparation
            .resolveConfiguredManifest(configured, null, null, null,
                List.of(rewriting("FIRST", "one"), rewriting("SECOND", "two")), "stub");

        assertEquals("one", resolved.manifest().environment().get("FIRST").value());
        assertEquals("two", resolved.manifest().environment().get("SECOND").value());
    }

    @Test
    void onlyADefaultManifestIsWithheldFromCreate() {
        SandboxAgentPreparation.ConfiguredManifest empty = SandboxAgentPreparation
            .resolveConfiguredManifest(null, null, null, null, List.of(), "stub");

        assertFalse(empty.passToCreate(),
            "handing a default manifest to a provider would override its natural root");

        SandboxAgentPreparation.ConfiguredManifest explicit = SandboxAgentPreparation
            .resolveConfiguredManifest(Manifest.builder().build(), null, null, null, List.of(), "stub");

        assertTrue(explicit.passToCreate(), "an explicitly configured default is still configuration");
    }

    @Test
    void dockerRefusesInContainerMountsBeforeAnythingReachesAContainer() {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("version", 1);
        record.put("root", "/workspace");
        record.put("entries", Map.of("data", Map.of(
            "type", "mount",
            "mountStrategy", Map.of("type", "in_container"))));
        Manifest configured = ManifestRecords.deserialize(record);

        assertThrows(SandboxMountConfigError.class, () -> SandboxAgentPreparation
            .resolveConfiguredManifest(configured, null, null, null, List.of(), "docker"));
    }
}
