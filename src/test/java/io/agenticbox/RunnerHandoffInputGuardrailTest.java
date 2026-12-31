package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.error.InputGuardrailTripwireTriggered;
import io.agenticbox.error.UserError;
import io.agenticbox.guardrail.Guardrails;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins the handoff input-guardrail rule: by default a transfer does not re-check the receiving
 * agent's input guardrails, and asking for the check means the guardrails see the filtered payload
 * that is really sent, which a server-managed conversation cannot offer.
 */
class RunnerHandoffInputGuardrailTest {
    private static final Model.ToolSpec TRANSFER =
            new Model.ToolSpec("transfer", "transfer", Agent.objectSchema());

    private static Agent target(AtomicInteger checks, boolean trips) {
        return Agent.builder("target")
                .inputGuardrail(Guardrails.defineInput("target-input", data -> {
                    checks.incrementAndGet();
                    return trips
                            ? Guardrails.FunctionOutput.tripwire(Agent.json("blocked"))
                            : Guardrails.FunctionOutput.allow(Agent.json("ok"));
                }))
                .model(request -> Model.Response.text("target done"))
                .build();
    }

    private static Agent writer() {
        var turns = new AtomicInteger();
        return Agent.builder("writer")
                .action(new Agent.Handoff(TRANSFER, "target", null, null))
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(Model.Response.call("c1", "transfer", Agent.json(Map.of()))),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("done"))
                .build();
    }

    @Test
    void aHandoffDoesNotRecheckTheReceivingAgentsGuardrailsByDefault() {
        var checks = new AtomicInteger();
        var target = target(checks, true);

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(writer(), target)).run("writer", "start"));

        assertEquals("target done", completed.finalOutput().asText());
        assertEquals(0, checks.get(), "the check is opt-in, so nothing runs at the transfer");
    }

    @Test
    void anOptedInRunChecksTheFilteredInputAndTripsTheReceivingAgent() {
        var checks = new AtomicInteger();
        var target = target(checks, true);
        var runner = new Runner(List.of(writer(), target), Runner.Config.builder()
                .runHandoffInputGuardrails(true)
                .build());

        var failure = assertThrows(InputGuardrailTripwireTriggered.class,
                () -> runner.run("writer", "start"));

        assertEquals(1, checks.get(), "the receiving agent's guardrail ran exactly once");
        assertEquals("blocked", failure.result().output().outputInfo().asText(),
                "the tripwire carries the receiving guardrail's verdict");
    }

    @Test
    void anOptedInRunLetsAPassingCheckThrough() {
        var checks = new AtomicInteger();
        var target = target(checks, false);
        var runner = new Runner(List.of(writer(), target), Runner.Config.builder()
                .runHandoffInputGuardrails(true)
                .build());

        var completed = assertInstanceOf(Runner.Completed.class, runner.run("writer", "start"));

        assertEquals("target done", completed.finalOutput().asText());
        assertEquals(1, checks.get());
        assertEquals("target-input",
                completed.inputGuardrailResults().get(completed.inputGuardrailResults().size() - 1)
                        .guardrail().name());
    }

    @Test
    void aServerManagedConversationRefusesTheHandoffCheck() {
        var checks = new AtomicInteger();
        var target = target(checks, false);
        var runner = new Runner(List.of(writer(), target), Runner.Config.builder()
                .runHandoffInputGuardrails(true)
                .build());

        var options = new Runner.Options(10, null, null, null, null, null, "conv-1");
        var failure = assertThrows(UserError.class,
                () -> runner.run("writer", List.of(Model.Item.user("start")), options));

        assertEquals(true, failure.getMessage().startsWith("Cannot check handoff input"));
        assertEquals(0, checks.get(), "the check is refused before any guardrail runs");
    }
}
