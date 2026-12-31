package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.capabilities.Capability;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Helpers for preparing a sandbox agent. Mirrors the pieces of
 * {@code sandbox/runtime/agentPreparation.ts} that do not need a runner loop, plus the instruction
 * composition the reference keeps inside {@code prepareSandboxAgent}.
 *
 * <p><b>Gap:</b> {@code prepareSandboxAgent} itself is not ported: it clones the agent and swaps its
 * instructions closure, and the JVM {@link io.agenticbox.Agent} is immutable with no clone hook. What
 * is portable lives here — capability cloning, binding, the required-capability check, the provider
 * data merge, manifest resolution, the editor path-access predicate and the instruction segment
 * order — so a caller can assemble the same pieces without an agent copy.</p>
 */
public final class SandboxAgentPreparation {

    private SandboxAgentPreparation() {}

    /**
     * Deep-copies a capability list. Mirrors {@code cloneSandboxCapabilities}: every element is
     * replaced by its own {@link Capability#copy()}.
     */
    public static List<Capability> cloneSandboxCapabilities(List<Capability> capabilities) {
        Objects.requireNonNull(capabilities, "capabilities must not be null");
        List<Capability> cloned = new ArrayList<>(capabilities.size());
        for (Capability capability : capabilities) {
            if (capability == null) {
                throw new IllegalArgumentException("capabilities must not contain null entries");
            }
            cloned.add(capability.copy());
        }
        return cloned;
    }

    /**
     * Binds freshly cloned capabilities to this turn's session, user, model, tracing parent and
     * workspace scope, mirroring the {@code bind(...).bindRunAs(...)...} chain in
     * {@code prepareSandboxAgent}. Capabilities are cloned first because their tools, instructions and
     * sampling parameters can all consult the live session.
     */
    public static List<Capability> bindCapabilities(
        List<Capability> capabilities,
        SandboxSession session,
        String runAs,
        String modelName,
        Object modelInstance,
        Object tracingParent,
        SandboxWorkspaceScope workspaceScope
    ) {
        List<Capability> bound = new ArrayList<>();
        for (Capability capability : cloneSandboxCapabilities(capabilities)) {
            bound.add(capability
                .bind(session)
                .bindRunAs(runAs)
                .bindModel(modelName, modelInstance)
                .bindTracingParent(tracingParent)
                .bindWorkspaceScope(workspaceScope));
        }
        return List.copyOf(bound);
    }

    /**
     * Refuses a capability set missing something a capability requires, mirroring the
     * {@code requiredCapabilityTypes()} loop in {@code prepareSandboxAgent}. The message lists the
     * missing types sorted, because the reference sorts them for a stable error.
     */
    public static void assertRequiredCapabilityTypes(List<Capability> capabilities) {
        Set<String> present = new LinkedHashSet<>();
        for (Capability capability : capabilities) {
            present.add(capability.type());
        }
        for (Capability capability : capabilities) {
            List<String> missing = new ArrayList<>();
            for (String required : capability.requiredCapabilityTypes()) {
                if (!present.contains(required)) {
                    missing.add(required);
                }
            }
            if (!missing.isEmpty()) {
                missing.sort(String::compareTo);
                throw new UserError(
                    capability.type() + " requires missing capabilities: "
                        + String.join(", ", missing),
                    null
                );
            }
        }
    }

    /**
     * Resolves the manifest a run works against, mirroring {@code resolveManifest}: the session's own
     * manifest wins, then the agent default, then an empty one — always with the run-as user materialized.
     */
    public static Manifest resolveManifest(Manifest sessionManifest, Manifest defaultManifest, String runAs) {
        Manifest candidate = sessionManifest != null
            ? sessionManifest
            : defaultManifest != null ? defaultManifest : Manifest.builder().build();
        return RunAsManifest.manifestWithRunAsUser(
            io.agenticbox.sandbox.manifest.ManifestCopies.cloneManifest(candidate), runAs);
    }

    /**
     * The manifest a run works against, plus whether it must be handed to {@code create()}. Mirrors the
     * {@code { manifest, passToCreate }} result of {@code resolveConfiguredManifest}.
     */
    public record ConfiguredManifest(Manifest manifest, boolean passToCreate) {}

    /**
     * Resolves the configured manifest the way {@code resolveConfiguredManifest} does: the caller's
     * configuration wins, then the agent default, then a provided session's own manifest. Capabilities
     * then get to rewrite it, in definition order, and a Docker backend rejects in-container mounts
     * before any of that reaches a container.
     *
     * <p>A provided session is already running, so the run-as user is not injected there — that would
     * describe a user the container does not have. {@code passToCreate} is false only for a purely
     * default manifest, because handing one to a provider would override its natural root defaults.</p>
     *
     * @param configuredManifest caller's manifest, or null
     * @param defaultManifest agent default manifest, or null
     * @param providedSessionManifest manifest of an already-running provided session, or null
     * @param runAs user commands run as; null leaves the manifest unchanged
     * @param capabilities capabilities whose {@code processManifest} rewrites the manifest
     * @param backendId the backend that will receive the manifest; {@code "docker"} gets the extra check
     */
    public static ConfiguredManifest resolveConfiguredManifest(
        Manifest configuredManifest,
        Manifest defaultManifest,
        Manifest providedSessionManifest,
        String runAs,
        List<? extends Capability> capabilities,
        String backendId
    ) {
        Manifest base = configuredManifest != null
            ? configuredManifest
            : defaultManifest != null ? defaultManifest : providedSessionManifest;
        Manifest initial = base != null
            ? io.agenticbox.sandbox.manifest.ManifestCopies.cloneManifest(base)
            : Manifest.builder().build();
        Manifest configured = providedSessionManifest != null
            ? initial
            : RunAsManifest.manifestWithRunAsUser(initial, runAs);
        if (capabilities != null) {
            for (Capability capability : capabilities) {
                configured = capability.processManifest(configured);
            }
        }
        if ("docker".equals(backendId)) {
            io.agenticbox.sandbox.mount.InContainerMounts.assertNoInContainerMounts(
                io.agenticbox.sandbox.manifest.ManifestRecords.serialize(configured).record());
        }
        return new ConfiguredManifest(configured, base != null || !configured.isDefault());
    }

    /** Recursively merges capability provider data into the agent's, mirroring {@code mergeSandboxProviderData}. */
    public static Map<String, Object> mergeSandboxProviderData(
        Map<String, Object> base, Map<String, Object> update
    ) {
        return mergePlainRecords(base == null ? Map.of() : base, update == null ? Map.of() : update);
    }

    /**
     * Nested record merge: a key present in both as records merges recursively, anything else is
     * replaced. Mirrors {@code mergePlainRecords}, keeping insertion order so provider payloads stay
     * byte-stable for tests that compare them.
     */
    public static Map<String, Object> mergePlainRecords(Map<String, Object> base, Map<String, Object> update) {
        Map<String, Object> merged = new LinkedHashMap<>(base);
        for (Map.Entry<String, Object> entry : update.entrySet()) {
            Object baseValue = merged.get(entry.getKey());
            if (baseValue instanceof Map<?, ?> baseMap && entry.getValue() instanceof Map<?, ?> updateMap) {
                merged.put(entry.getKey(), mergePlainRecords(stringKeyed(baseMap), stringKeyed(updateMap)));
                continue;
            }
            merged.put(entry.getKey(), entry.getValue());
        }
        return merged;
    }

    private static Map<String, Object> stringKeyed(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    /**
     * Applies the reference's {@code agent.baseInstructions ?? getDefaultSandboxInstructions()}
     * fallback: only a null (absent) base falls back, an explicitly empty one still means "no base
     * section" because the reference then drops the segment on its truthiness check.
     */
    public static String resolveBaseInstructions(String baseInstructions) {
        return baseInstructions == null
            ? SandboxRuntimePrompts.DEFAULT_SANDBOX_INSTRUCTIONS
            : baseInstructions;
    }

    /**
     * Assembles the instruction text in the order {@code prepareSandboxAgent} does: base instructions,
     * agent instructions, capability fragments, remote mount policy, then the rendered filesystem view.
     * Null or blank inputs drop their segment; segments are joined with a blank line.
     *
     * @param capabilityFragments one fragment per capability; null and blank entries are dropped the
     *     way the reference's {@code filter(Boolean)} does
     */
    public static String composeInstructions(
        String baseInstructions,
        String agentInstructions,
        List<String> capabilityFragments,
        String remoteMountPolicy,
        String filesystemInstructions
    ) {
        List<String> segments = new ArrayList<>();
        // The reference never composes without a base: an absent one is replaced by the default before
        // the emptiness check, so only an explicitly empty base drops the segment.
        String base = resolveBaseInstructions(baseInstructions);
        if (!base.isEmpty()) {
            segments.add(base);
        }
        if (agentInstructions != null && !agentInstructions.isEmpty()) {
            segments.add(SandboxRuntimePrompts.renderInstructionSection(
                "Agent instructions", agentInstructions));
        }
        List<String> fragments = new ArrayList<>();
        if (capabilityFragments != null) {
            for (String fragment : capabilityFragments) {
                if (fragment != null && !fragment.isEmpty()) {
                    fragments.add(fragment);
                }
            }
        }
        if (!fragments.isEmpty()) {
            segments.add(SandboxRuntimePrompts.renderInstructionSection(
                "Sandbox capability instructions", String.join("\n\n", fragments)));
        }
        if (remoteMountPolicy != null && !remoteMountPolicy.isEmpty()) {
            segments.add(SandboxRuntimePrompts.renderInstructionSection(
                "Sandbox remote mount policy", remoteMountPolicy));
        }
        if (filesystemInstructions != null) {
            segments.add(filesystemInstructions);
        }
        return String.join("\n\n", segments);
    }

    /**
     * Supplier form of {@link #composeInstructions(String, String, List, String, String)} for callers
     * whose base or agent instructions are computed per run, mirroring the function-valued
     * {@code baseInstructions} / {@code instructions} the reference supports. Each supplier is
     * consulted at most once and only when its segment can appear; a null base supplier means "use the
     * default sandbox instructions".
     */
    public static String composeInstructions(
        java.util.function.Supplier<String> baseInstructions,
        java.util.function.Supplier<String> agentInstructions,
        List<String> capabilityFragments,
        String remoteMountPolicy,
        String filesystemInstructions
    ) {
        String base = baseInstructions == null ? null : baseInstructions.get();
        return composeInstructions(
            resolveBaseInstructions(base),
            agentInstructions == null ? null : agentInstructions.get(),
            capabilityFragments,
            remoteMountPolicy,
            filesystemInstructions
        );
    }

    /**
     * Convenience wrapper that renders the last two segments from the manifest, mirroring the tail of
     * {@code prepareSandboxAgent}'s instructions closure.
     */
    public static String composeInstructions(
        String baseInstructions,
        String agentInstructions,
        List<String> capabilityFragments,
        Manifest runtimeManifest,
        SandboxWorkspaceScope workspaceScope,
        Predicate<String> canEditorAccessPath
    ) {
        String remoteMountPolicy =
            SandboxRuntimePrompts.renderRemoteMountPolicyInstructions(runtimeManifest, canEditorAccessPath);
        String filesystemInstructions =
            SandboxRuntimePrompts.renderFilesystemInstructions(runtimeManifest, workspaceScope);
        return composeInstructions(
            baseInstructions, agentInstructions, capabilityFragments, remoteMountPolicy, filesystemInstructions);
    }

    /**
     * Supplier form of the manifest-rendering wrapper above. A null base supplier falls back to the
     * default sandbox instructions, matching {@code renderBaseInstructions}.
     */
    public static String composeInstructions(
        java.util.function.Supplier<String> baseInstructions,
        java.util.function.Supplier<String> agentInstructions,
        List<String> capabilityFragments,
        Manifest runtimeManifest,
        SandboxWorkspaceScope workspaceScope,
        Predicate<String> canEditorAccessPath
    ) {
        String remoteMountPolicy =
            SandboxRuntimePrompts.renderRemoteMountPolicyInstructions(runtimeManifest, canEditorAccessPath);
        String filesystemInstructions =
            SandboxRuntimePrompts.renderFilesystemInstructions(runtimeManifest, workspaceScope);
        String base = baseInstructions == null ? null : baseInstructions.get();
        return composeInstructions(
            resolveBaseInstructions(base),
            agentInstructions == null ? null : agentInstructions.get(),
            capabilityFragments,
            remoteMountPolicy,
            filesystemInstructions
        );
    }

    /**
     * Resolves the editor-access predicate for this run, mirroring {@code resolveEditorPathAccess}
     * in {@code agentPreparation.ts}: ask the session for an editor, and if that editor exposes
     * {@link io.agenticbox.tools.hosted.Editor#canAccessPathForEdit()} use it. A session without an
     * editor, or an editor without the hook, yields {@code null} (the reference's {@code undefined}),
     * and the remote-mount policy then renders no path-based edit access.
     */
    public static Predicate<String> resolveEditorPathAccess(SandboxSession session, String runAs) {
        if (session == null) {
            return null;
        }
        io.agenticbox.tools.hosted.Editor editor = session.createEditor(runAs);
        return editor == null ? null : editor.canAccessPathForEdit();
    }

    /**
     * Gated form of {@link #resolveEditorPathAccess(SandboxSession, String)}: the reference only asks
     * for editor access when a {@code filesystem} capability is bound, because only that capability
     * can actually edit files.
     *
     * @param boundCapabilityTypes the capability type strings bound for this run; null or a set
     *     without {@code filesystem} means "no editor access"
     */
    public static Predicate<String> resolveEditorPathAccess(
        Set<String> boundCapabilityTypes,
        SandboxSession session,
        String runAs
    ) {
        if (boundCapabilityTypes == null
            || !boundCapabilityTypes.contains(io.agenticbox.sandbox.capabilities.FilesystemCapability.TYPE)) {
            return null;
        }
        return resolveEditorPathAccess(session, runAs);
    }
}

