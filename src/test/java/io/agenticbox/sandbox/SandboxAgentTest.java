package io.agenticbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.capabilities.CompactionCapability;
import io.agenticbox.sandbox.capabilities.FilesystemCapability;
import io.agenticbox.sandbox.capabilities.ShellCapability;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports {@code sandbox/agent.ts}: sandbox agent shape, defaults, runAs normalisation, clone. */
class SandboxAgentTest {

    private static Agent agent() {
        return Agent.builder("researcher").build();
    }

    @Test
    void defaultsFillCapabilitiesAndRuntimeManifest() {
        SandboxAgent sandbox = new SandboxAgent(SandboxAgentOptions.defaults(agent()));
        assertEquals("researcher", sandbox.name());
        assertNull(sandbox.defaultManifest());
        assertEquals(3, sandbox.capabilities().size());
        assertInstanceOf(FilesystemCapability.class, sandbox.capabilities().get(0));
        assertInstanceOf(ShellCapability.class, sandbox.capabilities().get(1));
        assertInstanceOf(CompactionCapability.class, sandbox.capabilities().get(2));
        assertNull(sandbox.runAs());
        assertEquals("/workspace", sandbox.runtimeManifest().root());
        assertNull(sandbox.baseInstructions());
        assertTrue(SandboxAgent.SANDBOX_AGENT_BRAND);
    }

    @Test
    void defaultManifestIsClonedAndBecomesTheRuntimeManifest() {
        Manifest manifest = Manifest.builder()
                .root("/work")
                .putEntry("notes", io.agenticbox.sandbox.entries.DirEntry.of(Map.of()))
                .build();
        SandboxAgent sandbox = new SandboxAgent(
                SandboxAgentOptions.builder(agent()).defaultManifest(manifest).build());

        assertNotSame(manifest, sandbox.defaultManifest());
        assertEquals("/work", sandbox.defaultManifest().root());
        assertEquals(manifest.entries().keySet(), sandbox.defaultManifest().entries().keySet());
        assertSame(sandbox.defaultManifest(), sandbox.runtimeManifest());
    }

    @Test
    void runAsStringsAreTrimmedAndUsersPassThrough() {
        assertEquals("dev", new SandboxAgent(
                SandboxAgentOptions.builder(agent()).runAs("  dev  ").build()).runAs());
        SandboxUser user = SandboxUser.builder("ops").build();
        assertSame(user, new SandboxAgent(
                SandboxAgentOptions.builder(agent()).runAs(user).build()).runAs());
        assertThrows(IllegalArgumentException.class,
                () -> SandboxAgentOptions.builder(agent()).runAs("   ").build());
    }

    @Test
    void baseInstructionsSupportTextAndFunctions() {
        SandboxBaseInstructions text = SandboxBaseInstructions.of("Be terse.");
        assertTrue(text.isText());
        assertEquals("Be terse.", text.resolve(null, null));

        Agent base = agent();
        SandboxAgent sandbox = new SandboxAgent(
                SandboxAgentOptions.builder(base).baseInstructions(text).build());
        assertEquals("Be terse.", sandbox.baseInstructions().resolve(null, sandbox));

        SandboxBaseInstructions dynamic = SandboxBaseInstructions.of(
                (runContext, agent) -> "Hello " + agent.name());
        SandboxAgent dynamicAgent = new SandboxAgent(
                SandboxAgentOptions.builder(base).baseInstructions(dynamic).build());
        assertFalse(dynamicAgent.baseInstructions().isText());
        assertEquals("Hello researcher", dynamicAgent.baseInstructions().resolve(null, dynamicAgent));
    }

    @Test
    void failingBaseInstructionsSurfaceAsIllegalState() {
        SandboxBaseInstructions failing = SandboxBaseInstructions.of(
                (runContext, agent) -> {
                    throw new java.io.IOException("boom");
                });
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> failing.resolve(null, null));
        assertInstanceOf(java.io.IOException.class, error.getCause());
    }

    @Test
    void copyKeepsValuesUnlessOverridden() {
        Manifest manifest = Manifest.builder()
                .root("/work")
                .extraPathGrants(List.of(SandboxPathGrantInit.builder("/logs").readOnly(true).build()))
                .build();
        SandboxAgent original = new SandboxAgent(SandboxAgentOptions.builder(agent())
                .defaultManifest(manifest)
                .runAs("dev")
                .build());

        SandboxAgent cloned = original.copy(null);
        assertEquals("researcher", cloned.name());
        assertEquals("dev", cloned.runAs());
        assertEquals("/work", cloned.defaultManifest().root());
        assertNotSame(original.defaultManifest(), cloned.defaultManifest());

        SandboxAgent overridden = original.copy(new SandboxAgent.Overrides()
                .agent(Agent.builder("writer").build())
                .capabilities(List.<Capability>of(FilesystemCapability.filesystem())));
        assertEquals("writer", overridden.name());
        assertEquals("dev", overridden.runAs());
        assertEquals(1, overridden.capabilities().size());
    }

    @Test
    void runtimeManifestCanBeReplacedButNotCleared() {
        SandboxAgent sandbox = new SandboxAgent(SandboxAgentOptions.defaults(agent()));
        Manifest replacement = Manifest.builder().root("/other").build();
        sandbox.setRuntimeManifest(replacement);
        assertSame(replacement, sandbox.runtimeManifest());
        assertThrows(NullPointerException.class, () -> sandbox.setRuntimeManifest(null));
    }
}
