package io.agenticbox.sandbox.capabilities;

import io.agenticbox.sandbox.error.SandboxConfigurationError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Base class for sandbox capabilities. Mirrors {@code Capability} in
 * {@code sandbox/capabilities/base.ts}.
 *
 * <p>TS clones a capability by copying own properties onto a prototype-less instance. The JVM has no
 * prototype chain to lean on, so a subclass either implements {@link #copy()} itself or accepts the
 * default shallow copy of its configuration through {@link #copyConfigurationInto(Capability)}. Bound
 * state (session, run-as user, model, tracing parent, workspace scope) is deliberately never copied:
 * a cloned capability is configuration, and binding is what makes it live.
 */
public abstract class Capability implements Cloneable {

    private SandboxSession session;
    private String runAs;
    private Object modelInstance;
    private Object tracingParent;
    private SandboxWorkspaceScope workspaceScope;

    /** Stable capability type, e.g. {@code "skills"} or {@code "compaction"}. */
    public abstract String type();

    /** Returns a configuration copy with no bindings; subclasses may override to copy their fields. */
    public Capability copy() {
        try {
            Capability cloned = (Capability) super.clone();
            cloned.session = null;
            cloned.runAs = null;
            cloned.modelInstance = null;
            cloned.tracingParent = null;
            cloned.workspaceScope = null;
            return cloned;
        } catch (CloneNotSupportedException error) {
            throw new IllegalStateException("Capability must support cloning: " + type(), error);
        }
    }

    /** Copies subclass configuration from {@code source}; the default assumes no extra state. */
    protected void copyConfigurationInto(Capability source) {
        // Most capabilities hold their configuration in final fields set by the constructor, and
        // overriding copy() is how they reproduce it.
    }

    public Capability bind(SandboxSession boundSession) {
        this.session = boundSession;
        return this;
    }

    public Capability bindRunAs(String runAsName) {
        this.runAs = runAsName;
        return this;
    }

    public Capability bindModel(String modelName, Object boundModelInstance) {
        this.modelInstance = boundModelInstance;
        return this;
    }

    public Capability bindTracingParent(Object parent) {
        this.tracingParent = parent;
        return this;
    }

    public Capability bindWorkspaceScope(SandboxWorkspaceScope scope) {
        this.workspaceScope = scope;
        return this;
    }

    public SandboxSession session() {
        return session;
    }

    public String runAs() {
        return runAs;
    }

    public Object modelInstance() {
        return modelInstance;
    }

    public Object tracingParent() {
        return tracingParent;
    }

    public SandboxWorkspaceScope workspaceScope() {
        return workspaceScope;
    }

    /** Resolves a manifest path against the bound workspace scope, when there is one. */
    protected String modelResourcePath(Manifest manifest, String path) {
        return workspaceScope == null ? path : workspaceScope.modelResourcePath(manifest.root(), path);
    }

    /** Capability types this one depends on, checked before the sandbox is created. */
    public Set<String> requiredCapabilityTypes() {
        return Set.of();
    }

    /** Tools contributed to the sandboxed agent. Empty unless the capability needs a runtime tool. */
    public List<Object> tools() {
        return List.of();
    }

    /** Rewrites the manifest before materialization. */
    public Manifest processManifest(Manifest manifest) {
        return manifest;
    }

    /** Extra instructions for the sandboxed agent, or null when the capability adds none. */
    public String instructions(Manifest manifest) {
        return null;
    }

    /** Model sampling overrides contributed by this capability. */
    public Map<String, Object> samplingParams(Map<String, Object> samplingParams) {
        return Map.of();
    }

    /** Rewrites the conversation before the model sees it. */
    public List<Object> processContext(List<Object> context) {
        return context;
    }

    /**
     * Returns the bound session or throws. Every capability that needs the session must go through
     * this rather than reading {@link #session()} directly, so a missing binding fails with a typed
     * configuration error instead of a null dereference.
     */
    protected SandboxSession requireBoundSession() {
        return requireBoundSession(type(), session);
    }

    public static SandboxSession requireBoundSession(String capabilityType, SandboxSession session) {
        if (session == null) {
            throw new SandboxConfigurationError(
                capitalize(capabilityType) + " capability is not bound to a SandboxSession",
                Map.of("capability", capabilityType)
            );
        }
        return session;
    }

    private static String capitalize(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }
}
