package io.agenticbox.run;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Model;
import io.agenticbox.model.ModelSettings;
import io.agenticbox.tracing.TracingConfig;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parent run-config plumbing for nested {@code AgentTool} runs, mirroring
 * {@code src/agentToolRunConfig.ts}.
 *
 * <p>The TypeScript module attaches the parent config to the tool-call details
 * object through a {@code Symbol.for(...)} property. The JVM port has no
 * property bags, so the attachment is kept in an identity-keyed registry: the
 * same {@code details} instance passed to
 * {@link #setAgentToolParentRunConfigOnDetails} is what
 * {@link #getAgentToolParentRunConfigFromDetails} looks up. Callers that build
 * {@link AgentToolCallDetails} explicitly can also set the legacy
 * {@code parentRunConfig} field directly.
 */
public final class AgentToolRunConfig {
    private AgentToolRunConfig() {}

    private static final List<String[]> TRANSPORT_OVERRIDE_ALIAS_KEYS = List.of(
            new String[] {"extra_headers", "extraHeaders"},
            new String[] {"extra_query", "extraQuery"},
            new String[] {"extra_body", "extraBody"});

    private static final Map<Object, PartialRunConfig> DETAILS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /** Mirrors {@code setAgentToolParentRunConfigOnDetails}. */
    public static void setAgentToolParentRunConfigOnDetails(Object details, PartialRunConfig parentRunConfig) {
        if (details == null) {
            return;
        }
        PartialRunConfig inherited = getInheritedAgentToolRunConfig(parentRunConfig, null, null);
        PartialRunConfig safe = inherited == null ? PartialRunConfig.empty() : inherited;
        // The invoking tool needs this policy even though nested runners do not inherit it.
        if (parentRunConfig != null && parentRunConfig.traceIncludeSensitiveData() != null) {
            safe = safe.withTraceIncludeSensitiveData(parentRunConfig.traceIncludeSensitiveData());
        }
        if (safe.isEmpty()) {
            return;
        }
        DETAILS.put(details, safe);
    }

    /** Mirrors {@code getAgentToolParentRunConfigFromDetails}. */
    public static PartialRunConfig getAgentToolParentRunConfigFromDetails(Object details) {
        if (details == null) {
            return null;
        }
        PartialRunConfig attached = DETAILS.get(details);
        if (attached != null) {
            return attached;
        }
        // Backward compatibility for direct/manual tool invocation callers.
        if (details instanceof AgentToolCallDetails callDetails) {
            return callDetails.parentRunConfig();
        }
        return null;
    }

    /**
     * Mirrors {@code getInheritedAgentToolRunConfig}. {@code explicitModel} is a
     * {@link String} or a {@link Model}, exactly like the TypeScript signature.
     *
     * @return the inherited subset, or {@code null} when nothing is inherited
     */
    public static PartialRunConfig getInheritedAgentToolRunConfig(PartialRunConfig parentRunConfig,
                                                                  PartialRunConfig toolRunConfigOverride,
                                                                  Object explicitModel) {
        if (parentRunConfig == null) {
            return null;
        }

        PartialRunConfig.Builder inherited = PartialRunConfig.builder();
        boolean overridesModelProvider = toolRunConfigOverride != null
                && toolRunConfigOverride.modelProvider() != null;

        if (parentRunConfig.modelProvider() != null) {
            inherited.modelProvider(parentRunConfig.modelProvider());
        }
        if (!overridesModelProvider && parentRunConfig.model() != null) {
            inherited.model(parentRunConfig.model());
        }
        if (!overridesModelProvider && parentRunConfig.modelSettings() != null) {
            ModelSettings inheritedModelSettings =
                    getSafeInheritedAgentToolModelSettings(parentRunConfig.modelSettings(), explicitModel);
            if (inheritedModelSettings != null) {
                inherited.modelSettings(inheritedModelSettings);
            }
        }
        if (parentRunConfig.sandbox() != null) {
            inherited.sandbox(parentRunConfig.sandbox());
        }
        if (parentRunConfig.toolExecution() != null) {
            inherited.toolExecution(parentRunConfig.toolExecution());
        }
        if (parentRunConfig.toolNotFoundBehavior() != null) {
            inherited.toolNotFoundBehavior(parentRunConfig.toolNotFoundBehavior());
        }
        if (parentRunConfig.toolNameCollisionPolicy() != null) {
            inherited.toolNameCollisionPolicy(parentRunConfig.toolNameCollisionPolicy());
        }
        if (parentRunConfig.tracing() != null) {
            inherited.tracing(parentRunConfig.tracing());
        }
        if (parentRunConfig.tracingDisabled() != null
                && (toolRunConfigOverride == null || toolRunConfigOverride.tracingDisabled() == null)) {
            inherited.tracingDisabled(parentRunConfig.tracingDisabled());
        }

        PartialRunConfig result = inherited.build();
        return result.isEmpty() ? null : result;
    }

    /** Mirrors {@code mergeAgentToolRunConfig}. */
    public static PartialRunConfig mergeAgentToolRunConfig(PartialRunConfig inheritedRunConfig,
                                                           PartialRunConfig toolRunConfigOverride) {
        if (inheritedRunConfig == null) {
            return toolRunConfigOverride == null ? PartialRunConfig.empty() : toolRunConfigOverride;
        }
        if (toolRunConfigOverride == null) {
            return inheritedRunConfig;
        }

        PartialRunConfig.Builder merged = inheritedRunConfig.toBuilder();
        if (toolRunConfigOverride.modelProvider() != null) {
            merged.modelProvider(toolRunConfigOverride.modelProvider());
        }
        if (toolRunConfigOverride.model() != null) {
            merged.model(toolRunConfigOverride.model());
        }
        if (toolRunConfigOverride.sandbox() != null) {
            merged.sandbox(toolRunConfigOverride.sandbox());
        }
        if (toolRunConfigOverride.toolExecution() != null) {
            merged.toolExecution(toolRunConfigOverride.toolExecution());
        }
        if (toolRunConfigOverride.toolNotFoundBehavior() != null) {
            merged.toolNotFoundBehavior(toolRunConfigOverride.toolNotFoundBehavior());
        }
        if (toolRunConfigOverride.toolNameCollisionPolicy() != null) {
            merged.toolNameCollisionPolicy(toolRunConfigOverride.toolNameCollisionPolicy());
        }
        if (toolRunConfigOverride.tracingDisabled() != null) {
            merged.tracingDisabled(toolRunConfigOverride.tracingDisabled());
        }
        if (toolRunConfigOverride.traceIncludeSensitiveData() != null) {
            merged.traceIncludeSensitiveData(toolRunConfigOverride.traceIncludeSensitiveData());
        }

        ModelSettings mergedModelSettings;
        if (inheritedRunConfig.modelSettings() == null) {
            mergedModelSettings = toolRunConfigOverride.modelSettings();
        } else if (toolRunConfigOverride.modelSettings() == null) {
            mergedModelSettings = inheritedRunConfig.modelSettings();
        } else {
            mergedModelSettings = mergeAgentToolModelSettings(inheritedRunConfig, toolRunConfigOverride);
        }
        if (mergedModelSettings != null) {
            merged.modelSettings(mergedModelSettings);
        }
        TracingConfig mergedTracing = mergeTracingConfig(inheritedRunConfig.tracing(), toolRunConfigOverride.tracing());
        if (mergedTracing != null) {
            merged.tracing(mergedTracing);
        }
        return merged.build();
    }

    // --- helpers -----------------------------------------------------------------

    /**
     * Mirrors {@code getSafeInheritedAgentToolModelSettings}: tool-selection
     * settings belong to the outer agent/tool set and are dropped, and an
     * explicit {@link Model} owns its client so parent transport overrides are
     * not carried across the boundary.
     */
    static ModelSettings getSafeInheritedAgentToolModelSettings(ModelSettings modelSettings, Object explicitModel) {
        if (modelSettings == null) {
            return null;
        }
        ModelSettings.Builder safe = modelSettings.toBuilder().toolChoice(null).parallelToolCalls(null);
        if (explicitModel instanceof Model && modelSettings.providerData() != null) {
            JsonNode providerData = modelSettings.providerData();
            if (providerData.isObject()) {
                ObjectNode copy = providerData.deepCopy();
                for (String[] aliases : TRANSPORT_OVERRIDE_ALIAS_KEYS) {
                    for (String key : aliases) {
                        copy.remove(key);
                    }
                }
                safe.providerData(copy);
            }
        }
        return safe.build();
    }

    private static ModelSettings mergeAgentToolModelSettings(PartialRunConfig inheritedRunConfig,
                                                             PartialRunConfig toolRunConfigOverride) {
        ModelSettings inherited = inheritedRunConfig.modelSettings();
        ModelSettings override = toolRunConfigOverride.modelSettings();
        if (inherited == null || override == null) {
            return null;
        }
        // ModelSettings.merge already deep-merges providerData; the alias pass below
        // reproduces the snake_case/camelCase unification the TypeScript module applies.
        ObjectNode mergedProviderData = mergeAgentToolProviderData(inherited.providerData(), override.providerData());
        ModelSettings merged = ModelSettings.merge(inherited, override);
        if (mergedProviderData == null) {
            return merged;
        }
        return merged.toBuilder().providerData(mergedProviderData).build();
    }

    private static ObjectNode mergeAgentToolProviderData(JsonNode inheritedProviderData,
                                                         JsonNode toolProviderData) {
        if (inheritedProviderData == null || toolProviderData == null) {
            return null;
        }
        if (!inheritedProviderData.isObject() || !toolProviderData.isObject()) {
            return null;
        }
        ObjectNode merged = inheritedProviderData.deepCopy();
        merged.setAll((ObjectNode) toolProviderData);
        for (String[] aliases : TRANSPORT_OVERRIDE_ALIAS_KEYS) {
            for (String key : aliases) {
                mergeNestedObjectMap(merged, (ObjectNode) inheritedProviderData, (ObjectNode) toolProviderData, key);
            }
        }
        for (String[] aliases : TRANSPORT_OVERRIDE_ALIAS_KEYS) {
            mergeTransportOverrideAliasMaps(merged, (ObjectNode) inheritedProviderData,
                    (ObjectNode) toolProviderData, aliases[0], aliases[1]);
        }
        return merged;
    }

    private static void mergeNestedObjectMap(ObjectNode target, ObjectNode inherited, ObjectNode override, String key) {
        JsonNode inheritedValue = inherited.get(key);
        JsonNode overrideValue = override.get(key);
        if (inheritedValue != null && inheritedValue.isObject()
                && overrideValue != null && overrideValue.isObject()) {
            ObjectNode merged = inheritedValue.deepCopy();
            merged.setAll((ObjectNode) overrideValue);
            target.set(key, merged);
        }
    }

    private static void mergeTransportOverrideAliasMaps(ObjectNode target, ObjectNode inherited, ObjectNode tool,
                                                        String snakeKey, String camelKey) {
        ObjectNode inheritedMerged = getMergedProviderDataAliasMap(inherited, snakeKey, camelKey);
        ObjectNode toolMerged = getMergedProviderDataAliasMap(tool, snakeKey, camelKey);
        if (inheritedMerged == null || toolMerged == null) {
            return;
        }
        ObjectNode mergedAliasMap = inheritedMerged.deepCopy();
        mergedAliasMap.setAll(toolMerged);
        for (String aliasKey : List.of(snakeKey, camelKey)) {
            if (inherited.has(aliasKey) || tool.has(aliasKey)) {
                target.set(aliasKey, mergedAliasMap.deepCopy());
            }
        }
    }

    private static ObjectNode getMergedProviderDataAliasMap(ObjectNode providerData, String firstKey, String secondKey) {
        JsonNode firstValue = providerData.get(firstKey);
        JsonNode secondValue = providerData.get(secondKey);
        boolean hasFirst = firstValue != null;
        boolean hasSecond = secondValue != null;
        if (!hasFirst && !hasSecond) {
            return null;
        }
        if ((hasFirst && !firstValue.isObject()) || (hasSecond && !secondValue.isObject())) {
            return null;
        }
        ObjectNode merged = firstValue == null ? com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode() : ((ObjectNode) firstValue).deepCopy();
        if (hasSecond) {
            merged.setAll((ObjectNode) secondValue);
        }
        return merged;
    }

    private static TracingConfig mergeTracingConfig(TracingConfig inherited, TracingConfig override) {
        if (inherited == null && override == null) {
            return null;
        }
        if (inherited == null) {
            return override;
        }
        if (override == null) {
            return inherited;
        }
        return TracingConfig.merge(inherited, override);
    }
}

