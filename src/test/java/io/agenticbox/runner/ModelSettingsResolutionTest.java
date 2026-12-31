package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.Agent;
import io.agenticbox.model.DefaultModel;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins the implicit-settings and legacy-model rules from {@code runner/modelSettings.ts}: a named
 * model contributes its family defaults, an explicit unnamed choice contributes nothing, and a
 * legacy model never receives reasoning knobs chosen for the default family.
 */
class ModelSettingsResolutionTest {

    private static JsonNode reasoningHeavySettings() {
        var settings = JsonNodeFactory.instance.objectNode();
        settings.put("temperature", 0.4);
        var providerData = settings.putObject("providerData");
        providerData.putObject("reasoning").put("effort", "high");
        providerData.putObject("text").put("verbosity", "high");
        providerData.put("reasoning_effort", "high");
        settings.putObject("reasoning").put("effort", "high").put("summary", "auto");
        settings.putObject("text").put("verbosity", "high");
        return settings;
    }

    @Test
    void aNamedGpt5ModelContributesItsFamilyDefaults() {
        JsonNode settings = ModelSettingsResolution.implicitSettings(true, "gpt-5.2");

        assertEquals("low", settings.path("text").path("verbosity").asText(),
                "GPT-5-and-newer models always get low verbosity");
        assertEquals("none", settings.path("reasoning").path("effort").asText(),
                "the table supplies this variant's default effort");
    }

    @Test
    void aLegacyModelContributesNothing() {
        JsonNode settings = ModelSettingsResolution.implicitSettings(true, "gpt-4o");

        assertTrue(settings.isEmpty(), "a legacy model has no family defaults to contribute");
    }

    @Test
    void anExplicitUnnamedModelContributesNothing() {
        JsonNode settings = ModelSettingsResolution.implicitSettings(true, null);

        assertTrue(settings.isEmpty(), "a caller-supplied model instance owns its own defaults");
    }

    @Test
    void anUntouchedConfigurationFallsBackToTheDefaultModelsDefaults() {
        JsonNode settings = ModelSettingsResolution.implicitSettings(false, null);

        assertEquals(DefaultModel.defaultModelSettingsJson(null), settings);
    }

    @Test
    void reasoningSettingsAreRecognizedInAllThreeProviderDataShapes() {
        var onlyReasoning = JsonNodeFactory.instance.objectNode();
        onlyReasoning.putObject("providerData").putObject("reasoning").put("effort", "low");
        var onlyVerbosity = JsonNodeFactory.instance.objectNode();
        onlyVerbosity.putObject("providerData").putObject("text").put("verbosity", "low");
        var onlyEffort = JsonNodeFactory.instance.objectNode();
        onlyEffort.putObject("providerData").put("reasoning_effort", "low");

        assertTrue(ModelSettingsResolution.hasReasoningSettings(onlyReasoning));
        assertTrue(ModelSettingsResolution.hasReasoningSettings(onlyVerbosity));
        assertTrue(ModelSettingsResolution.hasReasoningSettings(onlyEffort));
        assertFalse(ModelSettingsResolution.hasReasoningSettings(
                JsonNodeFactory.instance.objectNode().put("temperature", 0.2)));
    }

    @Test
    void strippingRemovesEveryReasoningKnobAndKeepsTheRest() {
        JsonNode stripped = ModelSettingsResolution.stripReasoningSettings(reasoningHeavySettings());

        assertEquals(0.4, stripped.path("temperature").asDouble(), "unrelated settings survive");
        assertTrue(stripped.path("providerData").path("reasoning").isMissingNode());
        assertTrue(stripped.path("providerData").path("reasoning_effort").isMissingNode());
        assertTrue(stripped.path("text").path("verbosity").isMissingNode());
        assertTrue(stripped.path("reasoning").path("effort").isMissingNode());
        assertTrue(stripped.path("reasoning").path("summary").isMissingNode());
    }

    @Test
    void aLegacyModelIsCleanedWhenTheDefaultFamilyRequiresReasoningSettings() {
        if (!DefaultModel.isGpt5OrNewerDefault()) return; // the rule only exists for that family

        JsonNode adjusted = ModelSettingsResolution.adjustForLegacyModel(
                true, reasoningHeavySettings(), reasoningHeavySettings(), "gpt-4o");

        assertTrue(adjusted.path("reasoning").path("effort").isMissingNode());
        assertTrue(adjusted.path("providerData").path("reasoning").isMissingNode());
    }

    @Test
    void aGpt5ModelKeepsItsReasoningSettings() {
        JsonNode settings = reasoningHeavySettings();

        JsonNode adjusted = ModelSettingsResolution.adjustForLegacyModel(true, settings, settings, "gpt-5.2");

        assertEquals("high", adjusted.path("reasoning").path("effort").asText(),
                "the cleanup only applies to legacy models");
    }

    @Test
    void anImplicitDefaultModelChoiceIsNotCleaned() {
        JsonNode settings = reasoningHeavySettings();

        JsonNode adjusted = ModelSettingsResolution.adjustForLegacyModel(false, settings, settings, "gpt-4o");

        assertEquals("high", adjusted.path("reasoning").path("effort").asText());
    }

    @Test
    void theRunnerSendsTheResolvedModelDefaults() {
        var captured = new java.util.ArrayList<io.agenticbox.Model.Request>();
        var agent = Agent.builder("assistant").modelName("gpt-5.2").build();
        var provider = (io.agenticbox.Model.Provider) name -> request -> {
            captured.add(request);
            return io.agenticbox.Model.Response.text("done");
        };

        new io.agenticbox.Runner(java.util.List.of(agent), provider, "gpt-5.2",
                new io.agenticbox.Runner.Retry(1, error -> false), null).run("assistant", "hello");

        assertEquals("low", captured.get(0).settings().path("text").path("verbosity").asText(),
                "the model's own defaults reach the request without any caller configuration");
    }

    @Test
    void anAdapterThatOwnsItsDefaultsGetsNoImplicitSettings() {
        var captured = new java.util.ArrayList<io.agenticbox.Model.Request>();
        var agent = Agent.builder("assistant").modelName("gpt-5.2").build();
        var provider = (io.agenticbox.Model.Provider) name -> new io.agenticbox.Model() {
            @Override public io.agenticbox.Model.Response respond(io.agenticbox.Model.Request request) {
                captured.add(request);
                return io.agenticbox.Model.Response.text("done");
            }

            @Override public SettingsPolicy settingsPolicy() { return SettingsPolicy.ADAPTER; }
        };

        new io.agenticbox.Runner(java.util.List.of(agent), provider, "gpt-5.2",
                new io.agenticbox.Runner.Retry(1, error -> false), null).run("assistant", "hello");

        assertTrue(captured.get(0).settings().isNull(),
                "the adapter supplies its own defaults, so the run layer adds none");
    }

    @Test
    void aCallerProvidedStoreSurvivesTheImplicitDefaults() {
        var captured = new java.util.ArrayList<io.agenticbox.Model.Request>();
        var typed = io.agenticbox.model.ModelSettings.builder()
                .store(true)
                .temperature(0.9)
                .build();
        var agent = Agent.builder("assistant").modelName("gpt-5.2").settings(typed).build();
        var provider = (io.agenticbox.Model.Provider) name -> request -> {
            captured.add(request);
            return io.agenticbox.Model.Response.text("done");
        };

        new io.agenticbox.Runner(java.util.List.of(agent), provider, "gpt-5.2",
                new io.agenticbox.Runner.Retry(1, error -> false), null).run("assistant", "hello");

        var settings = captured.get(0).settings();
        assertEquals(true, settings.path("store").asBoolean(), "an explicit store reaches the request");
        assertEquals(0.9, settings.path("temperature").asDouble());
        assertTrue(settings.path("text").isMissingNode(),
                "explicit agent settings suppress the model's family defaults");
    }

    @Test
    void theAgentStillWinsOverTheModelDefaults() {
        var captured = new java.util.ArrayList<io.agenticbox.Model.Request>();
        var agent = Agent.builder("assistant").modelName("gpt-5.2")
                .settings(Agent.json(Map.of("text", Map.of("verbosity", "high"))))
                .build();
        var provider = (io.agenticbox.Model.Provider) name -> request -> {
            captured.add(request);
            return io.agenticbox.Model.Response.text("done");
        };

        new io.agenticbox.Runner(java.util.List.of(agent), provider, "gpt-5.2",
                new io.agenticbox.Runner.Retry(1, error -> false), null).run("assistant", "hello");

        assertEquals("high", captured.get(0).settings().path("text").path("verbosity").asText(),
                "an explicit agent setting overrides the implicit default");
    }
}
