package io.agenticbox.sandbox.runtime;

import io.agenticbox.Model;
import java.util.Objects;

/**
 * A model selector for a sandbox run. Mirrors {@code SandboxRuntimeModel} in
 * {@code sandbox/runtime/agentPreparation.ts}, the union {@code string | Model |
 * ResolvedSandboxRuntimeModel}.
 *
 * <p>Java has no union, so this wrapper records which form the caller supplied. A bare model
 * instance keeps {@code model()} null until the runtime resolves its name, matching the reference
 * behaviour of naming a model only when one is available.</p>
 */
public final class SandboxRuntimeModel {

    private final String modelName;
    private final Model modelInstance;
    private final boolean resolved;

    private SandboxRuntimeModel(String modelName, Model modelInstance, boolean resolved) {
        this.modelName = modelName;
        this.modelInstance = modelInstance;
        this.resolved = resolved;
    }

    /** The {@code string} form: a model name resolved by the runtime. */
    public static SandboxRuntimeModel of(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            throw new IllegalArgumentException("sandbox runtime model name must not be blank");
        }
        return new SandboxRuntimeModel(modelName.trim(), null, false);
    }

    /** The {@code Model} form: an instance without a name. */
    public static SandboxRuntimeModel of(Model model) {
        Objects.requireNonNull(model, "model must not be null");
        return new SandboxRuntimeModel(null, model, false);
    }

    /** The resolved form: a name plus its instance. */
    public static SandboxRuntimeModel of(ResolvedSandboxRuntimeModel resolvedModel) {
        Objects.requireNonNull(resolvedModel, "resolved model must not be null");
        return new SandboxRuntimeModel(resolvedModel.model(), resolvedModel.modelInstance(), true);
    }

    /** Convenience for the resolved form from its parts. */
    public static SandboxRuntimeModel of(String modelName, Model model) {
        return of(new ResolvedSandboxRuntimeModel(modelName, model));
    }

    /** The model name, or null when the caller supplied only an instance. */
    public String modelName() {
        return modelName;
    }

    /** The model instance, or null when the caller supplied only a name. */
    public Model modelInstance() {
        return modelInstance;
    }

    /** True when the value came in as a {@link ResolvedSandboxRuntimeModel}. */
    public boolean isResolved() {
        return resolved;
    }

    /** True when only a name was supplied and the runtime must resolve the instance. */
    public boolean requiresResolution() {
        return modelName != null && modelInstance == null;
    }

    @Override
    public String toString() {
        return "SandboxRuntimeModel[" + (modelName == null ? "<instance>" : modelName)
                + (resolved ? ", resolved" : "") + "]";
    }
}
