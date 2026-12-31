package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import io.agenticbox.memory.MemorySession;
import io.agenticbox.runner.CallModelInputFilter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Pins session mirroring of the filtered payload: what the agent's input filter produced is what the
 * session stores, so a redacted turn is not replayed verbatim on the next run.
 */
class RunnerFilteredSessionTest {

    private static CallModelInputFilter redactingFilter() {
        return CallModelInputFilter.of(args -> {
            var payload = (com.fasterxml.jackson.databind.node.ObjectNode) args.modelData().deepCopy();
            var input = payload.putArray("input");
            var originals = args.modelData().path("input");
            for (var item : originals) {
                var redacted = ((com.fasterxml.jackson.databind.node.ObjectNode) item).deepCopy();
                if ("USER".equals(redacted.path("kind").asText())) {
                    redacted.put("data", "[redacted]");
                }
                input.add(redacted);
            }
            return payload;
        });
    }

    private static List<String> userTexts(MemorySession session) {
        var texts = new ArrayList<String>();
        for (var item : session.getItems()) {
            if (item.kind() == Model.Kind.USER) texts.add(item.data().asText());
        }
        return texts;
    }

    @Test
    void theSessionStoresTheFilteredTurnInput() {
        var session = new MemorySession();
        var agent = Agent.builder("assistant")
                .callModelInputFilter(redactingFilter())
                .model(request -> Model.Response.text("done"))
                .build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("secret")), session));

        assertEquals(List.of("[redacted]"), userTexts(session),
                "the session mirrors the model payload, not the raw input");
    }

    @Test
    void anUnfilteredAgentStillStoresTheOriginalTurnInput() {
        var session = new MemorySession();
        var agent = Agent.builder("assistant")
                .model(request -> Model.Response.text("done"))
                .build();

        new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("secret")), session);

        assertEquals(List.of("secret"), userTexts(session));
    }

    @Test
    void everyTurnOfAMultiTurnRunIsStoredInItsFilteredForm() {
        var session = new MemorySession();
        var turns = new java.util.concurrent.atomic.AtomicInteger();
        var agent = Agent.builder("assistant")
                .callModelInputFilter(redactingFilter())
                .model(request -> turns.getAndIncrement() == 0
                        ? new Model.Response(List.of(Model.Response.call("c1", "noop", json(java.util.Map.of()))),
                        new Model.Usage(1, 1, 1))
                        : Model.Response.text("done"))
                .action(new Agent.Tool(new Model.ToolSpec("noop", "noop", Agent.objectSchema()),
                        (ctx, args) -> json("ok")))
                .build();

        new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("secret")), session);

        assertEquals(List.of("[redacted]"), userTexts(session));
        assertEquals(4, session.getItems().size(),
                "the turn input, the call, the result and the reply are all stored");
    }
}
