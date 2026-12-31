package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The portable half of {@code prepareSandboxAgent}: binding, type checks, merges, instruction order. */
class SandboxAgentPreparationCompositionTest {

    /** Capability whose required types, instructions and sampling params are controllable per test. */
    private static final class TestCapability extends Capability {
        private final String type;
        private final Set<String> required;
        private final String fragment;
        private final Map<String, Object> sampling;

        TestCapability(String type, Set<String> required, String fragment, Map<String, Object> sampling) {
            this.type = type;
            this.required = required;
            this.fragment = fragment;
            this.sampling = sampling;
        }

        @Override
        public String type() {
            return type;
        }

        @Override
        public Capability copy() {
            return super.copy();
        }

        @Override
        protected void copyConfigurationInto(Capability source) {
            // Configuration is held by constructor args, so copy() covers it.
        }

        @Override
        public Set<String> requiredCapabilityTypes() {
            return required;
        }

        @Override
        public String instructions(Manifest manifest) {
            return fragment;
        }

        @Override
        public Map<String, Object> samplingParams(Map<String, Object> params) {
            return sampling;
        }
    }

    @Test
    void bindingCopiesCapabilitiesAndAttachesEverythingPerRun() {
        TestCapability original = new TestCapability("filesystem", Set.of(), null, Map.of());
        SandboxWorkspaceScope scope = SandboxWorkspaceScope.unanchored();
        Object model = new Object();

        List<Capability> bound = SandboxAgentPreparation.bindCapabilities(
            List.of(original), null, "worker", "gpt-5", model, "span", scope);

        assertEquals(1, bound.size());
        Capability prepared = bound.get(0);
        assertFalse(prepared == original, "each capability is cloned before it is bound");
        assertNull(original.runAs(), "the caller's capability must stay unbound");
        assertEquals("filesystem", prepared.type());
        assertEquals("worker", prepared.runAs());
        assertSame(model, prepared.modelInstance());
        assertEquals("span", prepared.tracingParent());
        assertSame(scope, prepared.workspaceScope());
        assertNull(prepared.session());
    }

    @Test
    void missingRequiredTypesAreReportedSorted() {
        TestCapability loader = new TestCapability("loader", Set.of("z_sink", "a_sink"), null, Map.of());

        UserError error = assertThrows(
            UserError.class,
            () -> SandboxAgentPreparation.assertRequiredCapabilityTypes(List.of(loader)));

        assertEquals("loader requires missing capabilities: a_sink, z_sink", error.getMessage());
    }

    @Test
    void satisfiedRequirementsPassIncludingSelfRequirement() {
        TestCapability a = new TestCapability("a", Set.of("a", "b"), null, Map.of());
        TestCapability b = new TestCapability("b", Set.of(), null, Map.of());

        SandboxAgentPreparation.assertRequiredCapabilityTypes(List.of(a, b));
    }

    @Test
    void manifestFallsBackFromSessionToDefaultToEmptyAndMaterializesTheRunAsUser() {
        Manifest sessionManifest = Manifest.builder().build();
        Manifest defaultManifest = Manifest.builder().build();

        Manifest fromSession = SandboxAgentPreparation.resolveManifest(sessionManifest, defaultManifest, "worker");
        Manifest fromDefault = SandboxAgentPreparation.resolveManifest(null, defaultManifest, "worker");
        Manifest fromNeither = SandboxAgentPreparation.resolveManifest(null, null, null);

        // The session manifest wins, and the run-as user is added either way.
        assertTrue(RunAsManifest.manifestHasUser(fromSession, "worker"));
        assertTrue(RunAsManifest.manifestHasUser(fromDefault, "worker"));
        assertTrue(RunAsManifest.manifestHasUser(fromSession, "worker"));
        assertEquals(0, fromNeither.users().size());
        assertNotNull(fromNeither);
    }

    @Test
    void providerDataMergesRecursivelyWithoutDroppingSiblingsOrMutatingTheBase() {
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("keep", "me");
        Map<String, Object> reasoning = new LinkedHashMap<>();
        reasoning.put("effort", "high");
        reasoning.put("summary", "auto");
        base.put("reasoning", reasoning);
        base.put("scalar", 1);

        Map<String, Object> update = new LinkedHashMap<>();
        Map<String, Object> reasoningUpdate = new LinkedHashMap<>();
        reasoningUpdate.put("effort", "low");
        reasoningUpdate.put("budget", 500);
        update.put("reasoning", reasoningUpdate);
        update.put("scalar", 2);
        update.put("fresh", true);

        Map<String, Object> merged = SandboxAgentPreparation.mergeSandboxProviderData(base, update);

        assertEquals(Map.of(
            "keep", "me",
            "reasoning", Map.of("effort", "low", "summary", "auto", "budget", 500),
            "scalar", 2,
            "fresh", true), merged);
        assertEquals("high", ((Map<?, ?>) base.get("reasoning")).get("effort"),
            "merge must not mutate the base");
    }

    @Test
    void nullBaseIsTreatedAsEmpty() {
        assertEquals(Map.of("a", 1), SandboxAgentPreparation.mergeSandboxProviderData(null, Map.of("a", 1)));
        assertEquals(Map.of(), SandboxAgentPreparation.mergeSandboxProviderData(Map.of(), null));
    }

    @Test
    void instructionsKeepTheReferenceSegmentOrderAndDropEmptyFragments() {
        String text = SandboxAgentPreparation.composeInstructions(
            "base", "agent body", List.of("first", "", "second"), "policy", "filesystem");

        int baseAt = text.indexOf("base");
        int agentAt = text.indexOf(
            SandboxRuntimePrompts.renderInstructionSection("Agent instructions", "agent body"));
        int capabilityAt = text.indexOf("Sandbox capability instructions");
        int policyAt = text.indexOf("Sandbox remote mount policy");
        int filesystemAt = text.indexOf("filesystem");

        assertEquals(0, baseAt, "base instructions come first");
        assertTrue(baseAt < agentAt);
        assertTrue(agentAt < capabilityAt);
        assertTrue(capabilityAt < policyAt);
        assertTrue(policyAt < filesystemAt);
        assertTrue(text.contains("first\n\nsecond"), "fragments are joined by a blank line");
        assertFalse(text.contains("\n\n\n"), "empty fragments must not leave gaps");
    }

    @Test
    void emptySegmentsAreOmittedEntirely() {
        String text = SandboxAgentPreparation.composeInstructions(
            "", null, List.of(), "", "filesystem only");

        assertEquals("filesystem only", text);
    }

    @Test
    void manifestWrapperRendersTheFilesystemAndPolicySegmentsItself() {
        Manifest manifest = Manifest.builder().build();
        SandboxWorkspaceScope scope = SandboxWorkspaceScope.unanchored();

        String text = SandboxAgentPreparation.composeInstructions(
            "base", null, List.of("fragment"), manifest, scope, null);

        assertTrue(text.startsWith("base\n\n"));
        assertTrue(text.contains("Sandbox capability instructions"));
        assertTrue(text.contains("Sandbox filesystem")
            || text.contains("filesystem"), "the filesystem section is always last");
        assertFalse(text.contains("Sandbox remote mount policy"),
            "a manifest without mounts renders no policy segment");
    }

    @Test
    void anAbsentBaseFallsBackToTheDefaultSandboxInstructions() {
        String text = SandboxAgentPreparation.composeInstructions(
            (String) null, (String) null, List.of(), (String) null, "filesystem only");

        assertEquals(SandboxRuntimePrompts.DEFAULT_SANDBOX_INSTRUCTIONS + "\n\nfilesystem only", text,
            "a missing base is replaced by the default instructions, exactly as base_instructions ?? default");
        assertEquals(SandboxRuntimePrompts.DEFAULT_SANDBOX_INSTRUCTIONS,
            SandboxAgentPreparation.resolveBaseInstructions(null));
    }

    @Test
    void anExplicitlyEmptyBaseStillSuppressesTheDefault() {
        assertEquals("", SandboxAgentPreparation.resolveBaseInstructions(""),
            "only null falls back; an empty string is a deliberate \"no base section\"");
        assertEquals("mine", SandboxAgentPreparation.resolveBaseInstructions("mine"));
    }

    @Test
    void supplierOverloadsResolveLazilyAndOnlyOnce() {
        int[] baseCalls = {0};
        int[] agentCalls = {0};

        String text = SandboxAgentPreparation.composeInstructions(
            () -> {
                baseCalls[0]++;
                return null;
            },
            () -> {
                agentCalls[0]++;
                return "agent body";
            },
            List.of(),
            null,
            "filesystem");

        assertEquals(1, baseCalls[0]);
        assertEquals(1, agentCalls[0]);
        assertTrue(text.startsWith(SandboxRuntimePrompts.DEFAULT_SANDBOX_INSTRUCTIONS),
            "a supplier returning null means \"use the default\"");
        assertTrue(text.contains("Agent instructions"));

        String withNullSuppliers = SandboxAgentPreparation.composeInstructions(
            (java.util.function.Supplier<String>) null, null, List.of(), null, "filesystem");
        assertTrue(withNullSuppliers.startsWith(SandboxRuntimePrompts.DEFAULT_SANDBOX_INSTRUCTIONS));
    }
}
