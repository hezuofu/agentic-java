package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pins the reference's multi-handoff rule: a response that asks for more than one transfer executes
 * only the first, and every ignored request is answered with
 * "Multiple handoffs detected, ignoring this one." instead of failing the run.
 */
class MultipleHandoffTest {

    private static final String IGNORED = "Multiple handoffs detected, ignoring this one.";

    private static Agent.Handoff transfer(String name, String target) {
        return new Agent.Handoff(new Model.ToolSpec(name, name, Agent.objectSchema()), target, null, null);
    }

    @Test
    void onlyTheFirstRequestedTransferRunsAndTheRestAreAnswered() {
        var alphaCalls = new AtomicInteger();
        var betaCalls = new AtomicInteger();
        var writerCalls = new AtomicInteger();
        var alpha = Agent.builder("alpha").model(request -> {
            alphaCalls.incrementAndGet();
            return Model.Response.text("alpha done");
        }).build();
        var beta = Agent.builder("beta").model(request -> {
            betaCalls.incrementAndGet();
            return Model.Response.text("beta done");
        }).build();
        var writer = Agent.builder("writer")
                .action(transfer("to_alpha", "alpha"))
                .action(transfer("to_beta", "beta"))
                .model(request -> writerCalls.incrementAndGet() == 1
                        ? new Model.Response(List.of(
                                call("call-alpha", "to_alpha", Agent.json(Map.of())),
                                call("call-beta", "to_beta", Agent.json(Map.of()))),
                                new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null)
                        : Model.Response.text("writer done"))
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(writer, alpha, beta)).run("writer", java.util.List.<Model.Item>of(Model.Item.user("start")),
                        new Runner.Options(10, null, null, null, null, null, "conv-1")));

        assertEquals("alpha", completed.lastAgent(), "the first requested transfer wins");
        assertEquals(1, alphaCalls.get(), "the selected transfer runs once");
        assertEquals(0, betaCalls.get(), "the ignored transfer never reaches its agent");
        assertEquals(1, writerCalls.get(), "the run does not bounce back to the writer");

        assertTrue(completed.newItems().stream().noneMatch(item -> "call-beta".equals(item.id())),
                "the ignored request is dropped from history, like the reference's step filter");
    }

    @Test
    void theIgnoredAnswerReachesTheReceivingAgent() {
        var seen = new java.util.concurrent.atomic.AtomicReference<List<Model.Item>>();
        var alpha = Agent.builder("alpha")
                .model(request -> {
                    seen.set(request.history());
                    return Model.Response.text("alpha done");
                })
                .build();
        var beta = Agent.builder("beta")
                .model(request -> Model.Response.text("beta done"))
                .build();
        var writer = Agent.builder("writer")
                .action(transfer("to_alpha", "alpha"))
                .action(transfer("to_beta", "beta"))
                .model(request -> new Model.Response(List.of(
                        call("call-alpha", "to_alpha", Agent.json(Map.of())),
                        call("call-beta", "to_beta", Agent.json(Map.of()))),
                        new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null))
                .build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(writer, alpha, beta)).run("writer", java.util.List.<Model.Item>of(Model.Item.user("start")),
                        new Runner.Options(10, null, null, null, null, null, "conv-1")));

        assertTrue(seen.get().stream().anyMatch(item -> Model.Kind.TOOL_RESULT == item.kind()
                        && IGNORED.equals(item.data().asText())),
                "the receiving agent sees that the second request was ignored: " + seen.get());
        assertTrue(seen.get().stream().noneMatch(item -> "call-beta".equals(item.id())
                        && Model.Kind.TOOL_CALL == item.kind()),
                "the ignored call item itself is never sent");
    }

    @Test
    void aSingleTransferStillCarriesTheTransferAcknowledgment() {
        var alpha = Agent.builder("alpha").model(request -> Model.Response.text("alpha done")).build();
        var writer = Agent.builder("writer")
                .action(transfer("to_alpha", "alpha"))
                .model(request -> new Model.Response(
                        List.of(call("call-alpha", "to_alpha", Agent.json(Map.of()))),
                        new Model.Usage(1, 1, 1), "resp-1", "req-1", null, null))
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(writer, alpha)).run("writer", "start"));

        assertEquals("alpha", completed.lastAgent());
        var acknowledgment = completed.newItems().stream()
                .filter(item -> Model.Kind.TOOL_RESULT == item.kind() && "call-alpha".equals(item.id()))
                .findFirst()
                .orElseThrow();
        assertTrue(acknowledgment.data().toString().contains("transferredTo"),
                "the selected transfer is acknowledged by its own result: " + acknowledgment.data());
    }
}
