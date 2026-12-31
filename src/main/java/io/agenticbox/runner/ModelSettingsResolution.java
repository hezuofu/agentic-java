package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.model.DefaultModel;

/**
 * The parts of model-resolution that shape settings rather than pick a model, mirroring
 * {@code runner/modelSettings.ts} and {@code getImplicitModelSettingsForResolvedModel}.
 */
public final class ModelSettingsResolution {

    private ModelSettingsResolution() {
    }

    /**
     * The defaults a model brings on its own: a named model contributes its family defaults, an
     * explicitly chosen model that has no name contributes nothing, and an untouched configuration
     * falls back to the default model's defaults.
     */
    public static JsonNode implicitSettings(boolean explicitlyModelSet, String resolvedModelName) {
        if (resolvedModelName != null && !resolvedModelName.trim().isEmpty()) {
            return DefaultModel.defaultModelSettingsJson(resolvedModelName);
        }
        if (explicitlyModelSet) {
            return JsonNodeFactory.instance.objectNode();
        }
        return DefaultModel.defaultModelSettingsJson(null);
    }

    /** Whether the settings carry any reasoning-model knob, in the reference's {@code providerData} view. */
    public static boolean hasReasoningSettings(JsonNode settings) {
        if (settings == null || !settings.isObject()) return false;
        JsonNode providerData = settings.path("providerData");
        if (!providerData.isObject()) return false;
        if (!providerData.path("reasoning").isMissingNode()) return true;
        if (!providerData.path("text").path("verbosity").isMissingNode()) return true;
        return !providerData.path("reasoning_effort").isMissingNode();
    }

    /**
     * Legacy cleanup: when the configured default belongs to the GPT-5-and-newer family but the run
     * explicitly picked a legacy model, the reasoning knobs that family would reject are dropped.
     * Mirrors {@code adjustModelSettingsForLegacyModel}.
     */
    public static JsonNode adjustForLegacyModel(boolean explicitlyModelSet, JsonNode agentSettings,
                                                JsonNode merged, String resolvedModelName) {
        if (merged == null || !merged.isObject()) return merged;
        boolean isLegacyModel = resolvedModelName != null && !resolvedModelName.trim().isEmpty()
                && !DefaultModel.isGpt5OrNewerReasoningModel(resolvedModelName);
        boolean hasReasoning = hasReasoningSettings(agentSettings) || hasReasoningSettings(merged);
        if (!DefaultModel.isGpt5OrNewerDefault() || !explicitlyModelSet || !isLegacyModel || !hasReasoning) {
            return merged;
        }
        return stripReasoningSettings(merged);
    }

    /**
     * Removes every reasoning knob from a copy of {@code settings}, leaving unrelated entries and
     * the surrounding objects intact.
     */
    public static JsonNode stripReasoningSettings(JsonNode settings) {
        if (settings == null || !settings.isObject()) return settings;
        ObjectNode stripped = ((ObjectNode) settings).deepCopy();
        if (stripped.path("providerData").isObject()) {
            ObjectNode providerData = ((ObjectNode) stripped.get("providerData")).deepCopy();
            providerData.remove("reasoning");
            providerData.remove("reasoning_effort");
            if (providerData.path("text").isObject()) {
                ObjectNode text = ((ObjectNode) providerData.get("text")).deepCopy();
                text.remove("verbosity");
                if (text.isEmpty()) providerData.remove("text");
                else providerData.set("text", text);
            }
            if (providerData.isEmpty()) stripped.remove("providerData");
            else stripped.set("providerData", providerData);
        }
        if (stripped.path("reasoning").isObject()) {
            ObjectNode reasoning = ((ObjectNode) stripped.get("reasoning")).deepCopy();
            reasoning.remove("effort");
            reasoning.remove("summary");
            if (reasoning.isEmpty()) stripped.remove("reasoning");
            else stripped.set("reasoning", reasoning);
        }
        if (stripped.path("text").isObject()) {
            ObjectNode text = ((ObjectNode) stripped.get("text")).deepCopy();
            text.remove("verbosity");
            if (text.isEmpty()) stripped.remove("text");
            else stripped.set("text", text);
        }
        return stripped;
    }
}
