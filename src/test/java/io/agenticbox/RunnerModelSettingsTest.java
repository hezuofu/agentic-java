package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.model.ModelSettings;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Pins the request settings merge order the reference applies in {@code #resolveModelForAgent}:
 * runner defaults first, then the agent's settings object, then its typed model settings.
 */
class RunnerModelSettingsTest {

    private static Agent agent(JsonNode settings, ModelSettings typed,
                               List<Model.Request> requests) {
        var builder = Agent.builder("assistant").model(request -> {
            requests.add(request);
            return Model.Response.text("done");
        });
        if (settings != null) builder.settings(settings);
        if (typed != null) builder.settings(typed);
        return builder.build();
    }

    @Test
    void runnerDefaultsReachTheRequestWhenTheAgentSpecifiesNothing() {
        var requests = new ArrayList<Model.Request>();
        var config = Runner.Config.builder()
                .modelSettings(Agent.json(java.util.Map.of("temperature", 0.2)))
                .build();

        new Runner(List.of(agent(null, null, requests)), config).run("assistant", "hello");

        assertEquals(0.2, requests.get(0).settings().path("temperature").asDouble(),
                "the runner-level default is sent");
    }

    @Test
    void theAgentsSettingsObjectOverridesTheRunnerDefault() {
        var requests = new ArrayList<Model.Request>();
        var config = Runner.Config.builder()
                .modelSettings(Agent.json(java.util.Map.of("temperature", 0.2, "top_p", 0.9)))
                .build();

        new Runner(List.of(agent(Agent.json(java.util.Map.of("temperature", 0.7)), null, requests)),
                config).run("assistant", "hello");

        var settings = requests.get(0).settings();
        assertEquals(0.7, settings.path("temperature").asDouble(), "the agent wins");
        assertEquals(0.9, settings.path("top_p").asDouble(), "untouched runner defaults survive");
    }

    @Test
    void typedModelSettingsOverrideBothLowerLayers() {
        var requests = new ArrayList<Model.Request>();
        var config = Runner.Config.builder()
                .modelSettings(Agent.json(java.util.Map.of("temperature", 0.2)))
                .build();
        var typed = ModelSettings.builder().temperature(0.1).build();

        new Runner(List.of(agent(Agent.json(java.util.Map.of("temperature", 0.7)), typed, requests)),
                config).run("assistant", "hello");

        assertEquals(0.1, requests.get(0).settings().path("temperature").asDouble(),
                "typed model settings are the final word");
    }

    @Test
    void withoutAnySettingsTheRequestCarriesNone() {
        var requests = new ArrayList<Model.Request>();

        new Runner(List.of(agent(null, null, requests))).run("assistant", "hello");

        // Model.Request normalizes absent settings to NullNode, the JVM stand-in for undefined.
        assertTrue(requests.get(0).settings().isNull());
    }
}
