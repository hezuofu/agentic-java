package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.capabilities.FilesystemCapability;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Ports the model selector and capability cloning from {@code agentPreparation.ts}. */
class SandboxAgentPreparationTest {

    private static final Model MODEL = request -> Model.Response.text("ok");

    @Test
    void namedModelsRequireResolution() {
        SandboxRuntimeModel model = SandboxRuntimeModel.of(" gpt-5 ");
        assertEquals("gpt-5", model.modelName());
        assertNull(model.modelInstance());
        assertTrue(model.requiresResolution());
        assertFalse(model.isResolved());
        assertThrows(IllegalArgumentException.class, () -> SandboxRuntimeModel.of("  "));
    }

    @Test
    void bareInstancesHaveNoName() {
        SandboxRuntimeModel model = SandboxRuntimeModel.of(MODEL);
        assertNull(model.modelName());
        assertSame(MODEL, model.modelInstance());
        assertFalse(model.requiresResolution());
        assertFalse(model.isResolved());
    }

    @Test
    void resolvedModelsKeepBothParts() {
        ResolvedSandboxRuntimeModel resolved = new ResolvedSandboxRuntimeModel("gpt-5", MODEL);
        SandboxRuntimeModel model = SandboxRuntimeModel.of(resolved);
        assertEquals("gpt-5", model.modelName());
        assertSame(MODEL, model.modelInstance());
        assertTrue(model.isResolved());
        assertFalse(model.requiresResolution());
        assertEquals("ResolvedSandboxRuntimeModel[gpt-5]", resolved.toString());
    }

    @Test
    void resolvedModelsValidateTheirParts() {
        assertThrows(IllegalArgumentException.class,
                () -> new ResolvedSandboxRuntimeModel("", MODEL));
        assertThrows(NullPointerException.class,
                () -> new ResolvedSandboxRuntimeModel("gpt-5", null));
    }

    @Test
    void capabilityCloningCopiesEveryEntry() {
        Capability original = FilesystemCapability.filesystem();
        List<Capability> cloned = SandboxAgentPreparation.cloneSandboxCapabilities(List.of(original));
        assertEquals(1, cloned.size());
        assertNotSame(original, cloned.get(0));
        assertEquals(original.type(), cloned.get(0).type());
        assertEquals(List.of(), SandboxAgentPreparation.cloneSandboxCapabilities(List.of()));
    }

    @Test
    void capabilityCloningRejectsNull() {
        assertThrows(NullPointerException.class,
                () -> SandboxAgentPreparation.cloneSandboxCapabilities(null));
        assertThrows(IllegalArgumentException.class,
                () -> SandboxAgentPreparation.cloneSandboxCapabilities(
                        java.util.Arrays.asList((Capability) null)));
    }
}
