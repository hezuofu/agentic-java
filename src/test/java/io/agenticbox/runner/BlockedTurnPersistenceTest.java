package io.agenticbox.runner;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.error.OutputGuardrailTripwireTriggered;
import io.agenticbox.guardrail.Guardrails;
import io.agenticbox.Session;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A blocked turn still has to settle what it owes the session: the effects that a resume could
 * replay safely are written as one blocked transaction, everything the guardrail refused stays out.
 */
class BlockedTurnPersistenceTest {
    private static final Model.ToolSpec MEASURE =
            new Model.ToolSpec("measure", "measure", Agent.objectSchema());

    private static Agent blocking(Model model) {
        return Agent.builder("writer")
                .outputGuardrail(Guardrails.defineOutput("block", data -> Guardrails.FunctionOutput.tripwire()))
                .model(model)
                .build();
    }

    @Test
    void aRejectedAnswerAloneLeavesTheSessionUntouched() {
        var session = new Session.Memory();
        var agent = blocking(request -> text("candidate"));

        assertThrows(OutputGuardrailTripwireTriggered.class, () -> new Runner(List.of(agent))
                .run("writer", List.of(Model.Item.user("start")),
                        new Runner.Options(5, session, null, null)));

        // Nothing the turn produced is replay-safe, so there is no transaction to record and the
        // rejected answer itself cannot become history.
        assertTrue(session.snapshot().items().isEmpty());
    }

    @Test
    void anExecutedToolIsKeptWithItsOutputReplacedByTheBlockedPlaceholder() {
        var session = new Session.Memory();
        var calls = new int[] {0};
        var agent = Agent.builder("writer")
                .outputGuardrail(Guardrails.defineOutput("block",
                        data -> Guardrails.FunctionOutput.tripwire()))
                .action(new Agent.Tool(MEASURE,
                        (context, arguments) -> Agent.json("6"),
                        io.agenticbox.tool.ApprovalPolicies.NEVER, null, null, null))
                .model(request -> ++calls[0] == 1
                        ? Model.Response.of(call("c1", "measure", Agent.json(java.util.Map.of())))
                        : text("candidate"))
                .build();

        assertThrows(OutputGuardrailTripwireTriggered.class, () -> new Runner(List.of(agent))
                .run("writer", List.of(Model.Item.user("start")),
                        new Runner.Options(5, session, null, null)));

        // The call ran and the runner committed its result, so the pair stays as the effect a resume
        // has to see — but the output a guardrail refused is replaced by the stand-in, and the
        // rejected answer itself never reaches history.
        var items = session.snapshot().items();
        assertEquals(2, items.size());
        var result = items.get(1).data();
        assertEquals("function_call_result", result.path("type").asText());
        assertEquals(OutputGuardrailBlockedMessages.OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT,
                result.path("output").asText());
        assertTrue(items.stream().noneMatch(item -> item.kind() == Model.Kind.ASSISTANT));
    }

    @Test
    void anAcceptedTurnKeepsTheToolOutputUnredacted() {
        var session = new Session.Memory();
        var calls = new int[] {0};
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(MEASURE,
                        (context, arguments) -> Agent.json("6"),
                        io.agenticbox.tool.ApprovalPolicies.NEVER, null, null, null))
                .model(request -> ++calls[0] == 1
                        ? Model.Response.of(call("c1", "measure", Agent.json(java.util.Map.of())))
                        : text("answer"))
                .build();

        new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                new Runner.Options(5, session, null, null));

        assertEquals(4, session.snapshot().items().size());
        assertEquals("6", session.snapshot().items().get(2).data().asText());
    }
}
