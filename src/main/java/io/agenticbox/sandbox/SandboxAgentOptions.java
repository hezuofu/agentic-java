package io.agenticbox.sandbox;

import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.capabilities.CompactionCapability;
import io.agenticbox.sandbox.capabilities.FilesystemCapability;
import io.agenticbox.sandbox.capabilities.ShellCapability;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.SandboxUser;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Options for {@link SandboxAgent}. Mirrors {@code SandboxAgentOptions} in {@code sandbox/agent.ts}:
 * the regular agent fields plus the sandbox-specific ones.
 *
 * <p>The {@code agent} field plays the role of TypeScript's inheritance from {@code Agent}: the JVM
 * {@link io.agenticbox.Agent} is final, so the sandbox agent composes one instead of extending it.</p>
 */
public final class SandboxAgentOptions {

    private final io.agenticbox.Agent agent;
    private final Manifest defaultManifest;
    private final SandboxBaseInstructions baseInstructions;
    private final List<Capability> capabilities;
    private final Object runAs;

    private SandboxAgentOptions(Builder builder) {
        this.agent = Objects.requireNonNull(builder.agent, "agent must not be null");
        this.defaultManifest = builder.defaultManifest;
        this.baseInstructions = builder.baseInstructions;
        this.capabilities = builder.capabilities;
        this.runAs = SandboxAgent.normalizeRunAs(builder.runAs);
    }

    public io.agenticbox.Agent agent() {
        return agent;
    }

    /** The manifest template, or null when the agent has none. */
    public Manifest defaultManifest() {
        return defaultManifest;
    }

    public SandboxBaseInstructions baseInstructions() {
        return baseInstructions;
    }

    public List<Capability> capabilities() {
        return capabilities;
    }

    /** A trimmed {@link String} or a {@link SandboxUser}, or null. */
    public Object runAs() {
        return runAs;
    }

    public static Builder builder(io.agenticbox.Agent agent) {
        return new Builder().agent(agent);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The options the reference applies when a field is omitted. */
    public static SandboxAgentOptions defaults(io.agenticbox.Agent agent) {
        return builder(agent).build();
    }

    public static final class Builder {
        private io.agenticbox.Agent agent;
        private Manifest defaultManifest;
        private SandboxBaseInstructions baseInstructions;
        private List<Capability> capabilities;
        private Object runAs;

        public Builder agent(io.agenticbox.Agent agent) {
            this.agent = agent;
            return this;
        }

        public Builder defaultManifest(Manifest manifest) {
            this.defaultManifest = manifest;
            return this;
        }

        public Builder baseInstructions(String instructions) {
            this.baseInstructions = instructions == null ? null : SandboxBaseInstructions.of(instructions);
            return this;
        }

        public Builder baseInstructions(SandboxBaseInstructions instructions) {
            this.baseInstructions = instructions;
            return this;
        }

        public Builder capabilities(List<Capability> capabilities) {
            this.capabilities = capabilities == null ? null : List.copyOf(new ArrayList<>(capabilities));
            return this;
        }

        public Builder capabilities(Capability... capabilities) {
            return capabilities(capabilities == null ? null : List.of(capabilities));
        }

        public Builder runAs(String user) {
            this.runAs = user;
            return this;
        }

        public Builder runAs(SandboxUser user) {
            this.runAs = user;
            return this;
        }

        public SandboxAgentOptions build() {
            return new SandboxAgentOptions(this);
        }
    }

    /** The capability list used when {@code capabilities} is omitted: filesystem, shell, compaction. */
    static List<Capability> defaultCapabilities() {
        return List.of(FilesystemCapability.filesystem(), ShellCapability.shell(),
                CompactionCapability.compaction());
    }
}


