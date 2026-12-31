package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.tool.ToolUseBehavior;
import io.agenticbox.tool.ToolUseBehaviors;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Wiring of {@code toolUseBehavior} onto {@link Agent}, mirroring {@code agent.ts}. */
class AgentToolUseBehaviorTest {

    @Test
    void defaultAgentContinuesAcrossToolCalls() {
        Agent agent = Agent.builder("plain").build();
        assertNull(agent.toolUseBehavior());
        assertFalse(agent.stopsOnFirstTool());
    }

    @Test
    void enumFlagStillDrivesTheStopDecision() {
        Agent agent = Agent.builder("first")
                .toolUse(Agent.ToolUse.FIRST_RESULT_AS_FINAL)
                .build();
        assertTrue(agent.stopsOnFirstTool());
    }

    @Test
    void explicitStopOnFirstToolBehaviorMatchesTheEnumFlag() {
        Agent agent = Agent.builder("first-behavior")
                .toolUseBehavior(ToolUseBehaviors.stopOnFirstTool())
                .build();
        assertSame(ToolUseBehaviors.stopOnFirstTool(), agent.toolUseBehavior());
        assertTrue(agent.stopsOnFirstTool());
    }

    @Test
    void customBehaviorWinsOverTheEnumFlag() {
        Agent agent = Agent.builder("custom")
                .toolUse(Agent.ToolUse.FIRST_RESULT_AS_FINAL)
                .toolUseBehavior(ToolUseBehaviors.runLlmAgain())
                .build();
        // A custom function is resolved per tool batch, so the pre-run check must not
        // short-circuit on the enum flag it replaced.
        assertFalse(agent.stopsOnFirstTool());
    }

    @Test
    void stopAtToolNamesIsNotTreatedAsAFirstToolStop() {
        ToolUseBehavior behavior = ToolUseBehaviors.stopAtToolNames(List.of("lookup"));
        Agent agent = Agent.builder("named").toolUseBehavior(behavior).build();
        assertSame(behavior, agent.toolUseBehavior());
        assertFalse(agent.stopsOnFirstTool());
    }

    @Test
    void toolUseAccessorExposesTheDeclarativeMode() {
        Agent agent = Agent.builder("mode").toolUse(Agent.ToolUse.FIRST_RESULT_AS_FINAL).build();
        assertSame(Agent.ToolUse.FIRST_RESULT_AS_FINAL, agent.toolUse());
    }

    @Test
    void nullBehaviorIsRejected() {
        Agent.Builder builder = Agent.builder("null");
        try {
            builder.toolUseBehavior(null);
            throw new AssertionError("expected NullPointerException");
        } catch (NullPointerException expected) {
            // Matches the Objects.requireNonNull guard used by the other builder setters.
        }
    }
}
