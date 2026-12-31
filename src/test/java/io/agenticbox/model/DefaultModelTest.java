package io.agenticbox.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Ports the decision table from {@code src/defaultModel.ts}. */
class DefaultModelTest {

    @Test
    void chatAliasesNeverRequireReasoningSettings() {
        assertFalse(DefaultModel.gpt5ReasoningSettingsRequired("gpt-5-chat-latest"));
        assertFalse(DefaultModel.gpt5ReasoningSettingsRequired("gpt-5.2-chat-latest"));
        assertFalse(DefaultModel.isGpt5OrNewerReasoningModel("gpt-5.3-chat-latest"));
    }

    @Test
    void plainGpt5ModelsRequireReasoningSettings() {
        assertTrue(DefaultModel.gpt5ReasoningSettingsRequired("gpt-5"));
        assertTrue(DefaultModel.gpt5ReasoningSettingsRequired("gpt-5.4-mini"));
        assertFalse(DefaultModel.gpt5ReasoningSettingsRequired("gpt-4o"));
        assertFalse(DefaultModel.gpt5ReasoningSettingsRequired(null));
    }

    @Test
    void newerFamilyIsDetectedByVersionNumber() {
        assertTrue(DefaultModel.isGpt5OrNewerReasoningModel("gpt-6-astra"));
        assertTrue(DefaultModel.isGpt5OrNewerReasoningModel("gpt-5.6-sol"));
        assertTrue(DefaultModel.isGpt5OrNewerReasoningModel("gpt-12"));
        assertFalse(DefaultModel.isGpt5OrNewerReasoningModel("gpt-4.5"));
        assertFalse(DefaultModel.isGpt5OrNewerReasoningModel("o4-mini"));
    }

    @Test
    void defaultModelPrefersTheEnvironmentThenTheBuiltInName() {
        String configured = io.agenticbox.config.Config.loadEnv()
                .get(DefaultModel.OPENAI_DEFAULT_MODEL_ENV_VARIABLE_NAME);
        if (configured == null || configured.isEmpty()) {
            assertEquals("gpt-5.6-luna", DefaultModel.getDefaultModel());
        } else {
            assertEquals(configured.toLowerCase(java.util.Locale.ROOT),
                    DefaultModel.getDefaultModel());
        }
    }

    @Test
    void reasoningDefaultsFollowTheTable() {
        assertEquals("low", DefaultModel.getDefaultReasoningEffort("gpt-6-astra"));
        assertEquals("low", DefaultModel.getDefaultReasoningEffort("gpt-5"));
        assertEquals("none", DefaultModel.getDefaultReasoningEffort("gpt-5.4-2026-01-01"));
        assertEquals("medium", DefaultModel.getDefaultReasoningEffort("gpt-5.4-pro"));
        assertEquals("none", DefaultModel.getDefaultReasoningEffort("gpt-5.6-luna"));
        assertNull(DefaultModel.getDefaultReasoningEffort("gpt-5.9-unknown"));
    }

    @Test
    void settingsForAReasoningModelCarryVerbosityAndEffort() {
        ModelSettings settings = DefaultModel.getDefaultModelSettings("gpt-5.4-pro");
        assertEquals("low", settings.text().get("verbosity").asText());
        assertEquals("medium", settings.reasoning().get("effort").asText());
    }

    @Test
    void settingsForAnUnknownReasoningVariantOmitTheEffort() {
        ModelSettings settings = DefaultModel.getDefaultModelSettings("gpt-5.9-unknown");
        assertEquals("low", settings.text().get("verbosity").asText());
        assertTrue(settings.reasoning() == null || settings.reasoning().isNull());
    }

    @Test
    void settingsForALegacyModelAreEmpty() {
        ModelSettings settings = DefaultModel.getDefaultModelSettings("gpt-4o");
        assertTrue(settings.toJson().isEmpty());
    }
}
