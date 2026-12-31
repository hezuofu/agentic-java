package io.agenticbox.run;

import io.agenticbox.Model;
import io.agenticbox.model.ModelSettings;
import io.agenticbox.runner.ToolExecutionConfig;
import io.agenticbox.runner.ToolNameCollisionPolicy;
import io.agenticbox.runner.ToolNotFoundBehavior;
import io.agenticbox.tracing.TracingConfig;

/**
 * The subset of run configuration a nested {@code AgentTool} run may inherit,
 * mirroring {@code Partial<RunConfig>} from src/run.ts as used by
 * {@code src/agentToolRunConfig.ts}.
 *
 * <p>A field is "absent" when it is {@code null}, matching the TypeScript
 * {@code undefined} checks ({@code typeof x !== 'undefined'}). This port has no
 * {@code RunConfig} type, so {@code sandbox} is carried as an opaque reference
 * and only its presence is inherited.
 */
public record PartialRunConfig(
        Model.Provider modelProvider,
        String model,
        ModelSettings modelSettings,
        Object sandbox,
        ToolExecutionConfig toolExecution,
        ToolNotFoundBehavior toolNotFoundBehavior,
        ToolNameCollisionPolicy toolNameCollisionPolicy,
        TracingConfig tracing,
        Boolean tracingDisabled,
        Boolean traceIncludeSensitiveData) {

    public static PartialRunConfig empty() {
        return new PartialRunConfig(null, null, null, null, null, null, null, null, null, null);
    }

    /** Mirrors {@code Object.keys(config).length > 0}. */
    public boolean isEmpty() {
        return modelProvider == null && model == null && modelSettings == null && sandbox == null
                && toolExecution == null && toolNotFoundBehavior == null
                && toolNameCollisionPolicy == null && tracing == null
                && tracingDisabled == null && traceIncludeSensitiveData == null;
    }

    public PartialRunConfig withTraceIncludeSensitiveData(Boolean value) {
        return new PartialRunConfig(modelProvider, model, modelSettings, sandbox, toolExecution,
                toolNotFoundBehavior, toolNameCollisionPolicy, tracing, tracingDisabled, value);
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public static Builder builder() {
        return new Builder(empty());
    }

    public static final class Builder {
        private Model.Provider modelProvider;
        private String model;
        private ModelSettings modelSettings;
        private Object sandbox;
        private ToolExecutionConfig toolExecution;
        private ToolNotFoundBehavior toolNotFoundBehavior;
        private ToolNameCollisionPolicy toolNameCollisionPolicy;
        private TracingConfig tracing;
        private Boolean tracingDisabled;
        private Boolean traceIncludeSensitiveData;

        private Builder(PartialRunConfig base) {
            modelProvider = base.modelProvider();
            model = base.model();
            modelSettings = base.modelSettings();
            sandbox = base.sandbox();
            toolExecution = base.toolExecution();
            toolNotFoundBehavior = base.toolNotFoundBehavior();
            toolNameCollisionPolicy = base.toolNameCollisionPolicy();
            tracing = base.tracing();
            tracingDisabled = base.tracingDisabled();
            traceIncludeSensitiveData = base.traceIncludeSensitiveData();
        }

        public Builder modelProvider(Model.Provider value) { modelProvider = value; return this; }
        public Builder model(String value) { model = value; return this; }
        public Builder modelSettings(ModelSettings value) { modelSettings = value; return this; }
        public Builder sandbox(Object value) { sandbox = value; return this; }
        public Builder toolExecution(ToolExecutionConfig value) { toolExecution = value; return this; }
        public Builder toolNotFoundBehavior(ToolNotFoundBehavior value) { toolNotFoundBehavior = value; return this; }
        public Builder toolNameCollisionPolicy(ToolNameCollisionPolicy value) { toolNameCollisionPolicy = value; return this; }
        public Builder tracing(TracingConfig value) { tracing = value; return this; }
        public Builder tracingDisabled(Boolean value) { tracingDisabled = value; return this; }
        public Builder traceIncludeSensitiveData(Boolean value) { traceIncludeSensitiveData = value; return this; }

        public PartialRunConfig build() {
            return new PartialRunConfig(modelProvider, model, modelSettings, sandbox, toolExecution,
                    toolNotFoundBehavior, toolNameCollisionPolicy, tracing, tracingDisabled,
                    traceIncludeSensitiveData);
        }
    }
}
