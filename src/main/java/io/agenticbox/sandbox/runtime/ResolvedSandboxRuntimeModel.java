package io.agenticbox.sandbox.runtime;

import io.agenticbox.Model;
import java.util.Objects;

/**
 * A sandbox runtime model whose instance is already resolved. Mirrors
 * {@code ResolvedSandboxRuntimeModel} in {@code sandbox/runtime/agentPreparation.ts}.
 *
 * @param model the model name used for logging and manifest provider data
 * @param modelInstance the resolved model instance
 */
public record ResolvedSandboxRuntimeModel(String model, Model modelInstance) {

    public ResolvedSandboxRuntimeModel {
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("resolved sandbox runtime model requires a name");
        }
        Objects.requireNonNull(modelInstance, "modelInstance must not be null");
    }

    @Override
    public String toString() {
        return "ResolvedSandboxRuntimeModel[" + model + "]";
    }
}
