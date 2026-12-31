package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.memory.SandboxMemoryPhaseRunner;
import io.agenticbox.sandbox.memory.SandboxMemoryRollouts;

/**
 * Inputs for {@link SandboxRuntimeManager#finalizeRuntime}, mirroring the {@code args} object of
 * {@code finalizeSandboxRuntime} in {@code runner/sandbox.ts}: whether interrupted sessions must be
 * preserved, the completed turn's identifiers, the memory binding to flush, and the agent span to
 * close.
 *
 * <p>The TypeScript helper also disposes computers resolved for the run. The JVM port has no
 * computer registry on the run context, so that step has no counterpart and is documented rather than
 * faked.
 */
public record SandboxRuntimeFinalizeArgs(
    boolean preserveSessionsForInterruption,
    boolean finishAgentSpanForInterruption,
    Throwable runError,
    String conversationId,
    String sdkSessionId,
    String groupId,
    SandboxPreparedAgent.SandboxMemoryBinding activeMemory,
    SandboxMemoryRollouts.RolloutSource memorySource,
    SandboxMemoryPhaseRunner memoryRunner,
    Object tracingParent,
    Object agentSpan
) {

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private boolean preserveSessionsForInterruption;
        private boolean finishAgentSpanForInterruption;
        private Throwable runError;
        private String conversationId;
        private String sdkSessionId;
        private String groupId;
        private SandboxPreparedAgent.SandboxMemoryBinding activeMemory;
        private SandboxMemoryRollouts.RolloutSource memorySource;
        private SandboxMemoryPhaseRunner memoryRunner;
        private Object tracingParent;
        private Object agentSpan;

        public Builder preserveSessionsForInterruption(boolean value) {
            this.preserveSessionsForInterruption = value;
            return this;
        }

        public Builder finishAgentSpanForInterruption(boolean value) {
            this.finishAgentSpanForInterruption = value;
            return this;
        }

        public Builder runError(Throwable value) {
            this.runError = value;
            return this;
        }

        public Builder conversationId(String value) {
            this.conversationId = value;
            return this;
        }

        public Builder sdkSessionId(String value) {
            this.sdkSessionId = value;
            return this;
        }

        public Builder groupId(String value) {
            this.groupId = value;
            return this;
        }

        public Builder activeMemory(SandboxPreparedAgent.SandboxMemoryBinding value) {
            this.activeMemory = value;
            return this;
        }

        public Builder memorySource(SandboxMemoryRollouts.RolloutSource value) {
            this.memorySource = value;
            return this;
        }

        public Builder memoryRunner(SandboxMemoryPhaseRunner value) {
            this.memoryRunner = value;
            return this;
        }

        public Builder tracingParent(Object value) {
            this.tracingParent = value;
            return this;
        }

        public Builder agentSpan(Object value) {
            this.agentSpan = value;
            return this;
        }

        public SandboxRuntimeFinalizeArgs build() {
            return new SandboxRuntimeFinalizeArgs(
                preserveSessionsForInterruption,
                finishAgentSpanForInterruption,
                runError,
                conversationId,
                sdkSessionId,
                groupId,
                activeMemory,
                memorySource,
                memoryRunner,
                tracingParent,
                agentSpan
            );
        }
    }
}
