package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins {@code maybeResetToolChoice}: once an agent has actually used a tool, the next model call
 * must not repeat the stale {@code toolChoice} hint, unless it was pinned to {@code none}.
 */
class RunnerToolChoiceResetTest {

    private static List<Model.Request> run(Agent.Builder builder, int turns) {
        var captured = new ArrayList<Model.Request>();
        var turn = new AtomicInteger();
        var agent = builder.model(request -> {
            captured.add(request);
            if (turn.getAndIncrement() < turns) {
                return new Model.Response(List.of(Model.Response.call("c" + turn.get(), "publish",
                        json(Map.of()))), new Model.Usage(1, 1, 1), "resp", "req", null, null);
            }
            return Model.Response.text("done");
        }).build();
        assertInstanceOf(Runner.Completed.class, new Runner(List.of(agent))
                .run(agent.name(), List.of(Model.Item.user("go")), Runner.Options.defaults()));
        return captured;
    }

    private static Agent.Builder agentWithToolClaiming(JsonNode settings) {
        var tool = new Agent.Tool(new Model.ToolSpec("publish", "publish", Agent.objectSchema()),
                (ctx, args) -> json("published"));
        return Agent.builder("writer").action(tool).settings(settings);
    }

    @Test
    void theToolChoiceIsDroppedOnceTheAgentUsedATool() {
        var requests = run(agentWithToolClaiming(json(Map.of("toolChoice", "required"))), 1);

        assertEquals(2, requests.size());
        assertEquals("required", requests.get(0).settings().path("toolChoice").asText(),
                "the first call still asks for a tool: none has been used yet");
        assertFalse(requests.get(1).settings().has("toolChoice"),
                "the second call lets the model decide again");
    }

    @Test
    void aToolChoiceOfNoneIsKept() {
        var requests = run(agentWithToolClaiming(json(Map.of("toolChoice", "none"))), 1);

        assertEquals("none", requests.get(1).settings().path("toolChoice").asText(),
                "an explicit 'none' is a decision, not a stale hint");
    }

    @Test
    void anAgentThatNeverUsedAToolKeepsItsToolChoice() {
        var requests = run(agentWithToolClaiming(json(Map.of("toolChoice", "required"))), 0);

        assertEquals(1, requests.size());
        assertEquals("required", requests.get(0).settings().path("toolChoice").asText());
    }

    @Test
    void optsOutWithResetToolChoiceFalse() {
        var builder = agentWithToolClaiming(json(Map.of("toolChoice", "required")))
                .resetToolChoice(false);
        var requests = run(builder, 1);

        assertEquals("required", requests.get(1).settings().path("toolChoice").asText(),
                "an agent that opted out keeps its hint");
    }

    @Test
    void theResetLeavesOtherSettingsAlone() {
        var requests = run(agentWithToolClaiming(json(Map.of("toolChoice", "required", "temperature", 0.3))), 1);

        assertTrue(requests.get(1).settings().has("temperature"));
        assertEquals(0.3, requests.get(1).settings().path("temperature").asDouble());
    }
}
