package io.agenticbox.sandbox;

import io.agenticbox.Agent;
import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestCopies;
import io.agenticbox.sandbox.manifest.SandboxUser;
import java.util.List;
import java.util.Objects;

/**
 * A sandbox-capable agent. Mirrors {@code SandboxAgent} in {@code sandbox/agent.ts}.
 *
 * <p>The reference extends {@code Agent}; the JVM {@link Agent} is final, so this class composes
 * one and delegates the shared agent surface to it. The sandbox fields keep the reference
 * semantics: the default manifest is deep-copied on construction, capabilities fall back to the
 * sandbox defaults, {@code runAs} is normalised, and the runtime manifest starts as either the
 * default manifest or an empty one.</p>
 */
public final class SandboxAgent {

    /** Mirrors {@code SANDBOX_AGENT_BRAND}: the brand is always true for this type. */
    public static final boolean SANDBOX_AGENT_BRAND = true;

    private final Agent agent;
    private final Manifest defaultManifest;
    private final SandboxBaseInstructions baseInstructions;
    private final List<Capability> capabilities;
    private final Object runAs;
    private Manifest runtimeManifest;

    public SandboxAgent(SandboxAgentOptions options) {
        Objects.requireNonNull(options, "options must not be null");
        this.agent = options.agent();
        this.defaultManifest = options.defaultManifest() == null
                ? null
                : ManifestCopies.cloneManifest(options.defaultManifest());
        this.baseInstructions = options.baseInstructions();
        this.capabilities = options.capabilities() == null
                ? SandboxAgentOptions.defaultCapabilities()
                : options.capabilities();
        this.runAs = options.runAs();
        this.runtimeManifest = this.defaultManifest != null ? this.defaultManifest : Manifest.create();
    }

    /** The wrapped agent. */
    public Agent agent() {
        return agent;
    }

    public String name() {
        return agent.name();
    }

    /** The manifest template, or null when none was supplied. */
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

    /** The manifest the current run is using. */
    public Manifest runtimeManifest() {
        return runtimeManifest;
    }

    /** Replaces the runtime manifest, mirroring the mutable {@code runtimeManifest} field. */
    public void setRuntimeManifest(Manifest manifest) {
        this.runtimeManifest = Objects.requireNonNull(manifest, "runtime manifest must not be null");
    }

    /**
     * Returns a copy with the supplied overrides, mirroring {@code SandboxAgent.clone(config)}.
     * Null overrides keep the current agent's values.
     */
    public SandboxAgent copy(Overrides overrides) {
        Overrides effective = overrides == null ? new Overrides() : overrides;
        SandboxAgentOptions.Builder builder = SandboxAgentOptions.builder(
                effective.agent != null ? effective.agent : agent);
        builder.defaultManifest(effective.defaultManifest != null ? effective.defaultManifest : defaultManifest);
        builder.baseInstructions(effective.baseInstructions != null ? effective.baseInstructions : baseInstructions);
        builder.capabilities(effective.capabilities != null ? effective.capabilities : capabilities);
        Object effectiveRunAs = effective.runAs != null ? effective.runAs : runAs;
        if (effectiveRunAs instanceof String text) {
            builder.runAs(text);
        } else if (effectiveRunAs instanceof SandboxUser user) {
            builder.runAs(user);
        }
        return new SandboxAgent(builder.build());
    }

    /**
     * Normalises a run-as selector. Mirrors {@code normalizeRunAs}: a string is trimmed and must be
     * non-empty, a {@link SandboxUser} is passed through, and null stays null.
     */
    static Object normalizeRunAs(Object runAs) {
        if (runAs == null) {
            return null;
        }
        if (runAs instanceof String text) {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                throw new IllegalArgumentException("SandboxAgent runAs must be non-empty.");
            }
            return trimmed;
        }
        if (runAs instanceof SandboxUser user) {
            return user;
        }
        throw new IllegalArgumentException(
                "SandboxAgent runAs must be a String, a SandboxUser, or null; got "
                        + runAs.getClass().getName());
    }

    /** Nullable overrides for {@link #copy(Overrides)}. */
    public static final class Overrides {
        private Agent agent;
        private Manifest defaultManifest;
        private SandboxBaseInstructions baseInstructions;
        private List<Capability> capabilities;
        private Object runAs;

        public Overrides agent(Agent value) {
            this.agent = value;
            return this;
        }

        public Overrides defaultManifest(Manifest value) {
            this.defaultManifest = value;
            return this;
        }

        public Overrides baseInstructions(SandboxBaseInstructions value) {
            this.baseInstructions = value;
            return this;
        }

        public Overrides capabilities(List<Capability> value) {
            this.capabilities = value;
            return this;
        }

        public Overrides runAs(String value) {
            this.runAs = value;
            return this;
        }

        public Overrides runAs(SandboxUser value) {
            this.runAs = value;
            return this;
        }
    }
}

