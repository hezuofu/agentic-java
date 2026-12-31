package io.agenticbox.runner;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Pins {@link FilterApplication} against the reference's {@code applyCallModelInputFilter}: the
 * no-filter path only deduplicates and reports identity sources, a filter can rewrite the payload
 * and the instructions, and every returned item is traced back to its original by content or by
 * positional fallback.
 */
class FilterApplicationTest {

    private static Model.Item user(String text) {
        return Model.Item.user(text);
    }

    @Test
    void withoutAFilterTheInputIsOnlyDeduplicatedWithIdentitySources() {
        var first = user("same");
        var second = user("same");
        var other = Model.Item.assistant(json("reply"));

        var result = FilterApplication.apply(Agent.builder("a").build(), null, null,
                List.of(first, other, second), "instructions");

        assertEquals(2, result.modelInput().size(), "duplicate keys collapse to the latest copy");
        assertSame(second, result.modelInput().get(0), "the latest copy wins");
        assertEquals(List.of(FilterApplication.KIND_IDENTITY, FilterApplication.KIND_IDENTITY),
                result.sourceMatchKinds());
        assertEquals("instructions", result.instructions());
        assertEquals(false, result.filterApplied());
        assertEquals(false, result.preserveInputIdentity());
    }

    @Test
    void aFilterCanRewriteItemsAndInstructions() {
        var kept = user("keep");
        var dropped = user("drop");
        var seen = new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
        var filter = CallModelInputFilter.of(args -> {
            seen.add(args.modelData());
            var payload = (com.fasterxml.jackson.databind.node.ObjectNode) args.modelData().deepCopy();
            var input = payload.putArray("input");
            for (var item : args.modelData().path("input")) {
                if (!"drop".equals(item.path("data").asText())) input.add(item);
            }
            payload.put("instructions", "redacted");
            return payload;
        });

        var result = FilterApplication.apply(Agent.builder("a").build(), filter, null,
                List.of(kept, dropped), "original");

        assertEquals(1, result.modelInput().size());
        assertEquals("keep", result.modelInput().get(0).data().asText());
        assertEquals("redacted", result.instructions(), "a filter may replace the instructions");
        assertTrue(result.filterApplied());
        assertEquals(1, seen.size(), "the filter ran exactly once with the prepared payload");
        assertEquals("original", seen.get(0).path("instructions").asText(),
                "the filter receives the unprepared instructions");
    }

    @Test
    void aFilterMayDropTheInstructions() {
        var filter = CallModelInputFilter.of(args -> {
            var payload = (com.fasterxml.jackson.databind.node.ObjectNode) args.modelData().deepCopy();
            payload.putNull("instructions");
            return payload;
        });

        var result = FilterApplication.apply(Agent.builder("a").build(), filter, null,
                List.of(user("keep")), "original");

        assertNull(result.instructions(), "an explicit null instructions value is honored");
    }

    @Test
    void redactedItemsAreTracedBackToTheirOriginalByContent() {
        var secret = user("secret-value");
        var filter = CallModelInputFilter.of(args -> {
            var payload = (com.fasterxml.jackson.databind.node.ObjectNode) args.modelData().deepCopy();
            var input = payload.putArray("input");
            for (var item : args.modelData().path("input")) {
                var redacted = ((com.fasterxml.jackson.databind.node.ObjectNode) item).deepCopy();
                redacted.put("data", "[redacted]");
                input.add(redacted);
            }
            return payload;
        });

        var result = FilterApplication.apply(Agent.builder("a").build(), filter, null,
                List.of(secret), "original");

        assertEquals("[redacted]", result.modelInput().get(0).data().asText());
        assertSame(secret, result.sourceItems().get(0),
                "the source pointer survives redaction so delta bookkeeping stays intact");
        assertEquals(List.of(FilterApplication.KIND_FALLBACK), result.sourceMatchKinds(),
                "a fully redacted payload can only be matched by position");
    }

    @Test
    void injectedItemsHaveNoSource() {
        var original = user("keep");
        var filter = CallModelInputFilter.of(args -> {
            var payload = (com.fasterxml.jackson.databind.node.ObjectNode) args.modelData().deepCopy();
            var input = payload.putArray("input");
            for (var item : args.modelData().path("input")) input.add(item);
            var added = input.addObject();
            added.put("kind", "USER");
            added.putNull("id");
            added.putNull("name");
            added.put("data", "injected");
            return payload;
        });

        var result = FilterApplication.apply(Agent.builder("a").build(), filter, null,
                List.of(original), "original");

        assertEquals(2, result.modelInput().size());
        assertEquals(List.of(FilterApplication.KIND_CONTENT, FilterApplication.KIND_INJECTED),
                result.sourceMatchKinds());
        assertNull(result.sourceAt(1), "an injected item has no original behind it");
    }

    @Test
    void aFilterThatReturnsNoArrayIsRejected() {
        var filter = CallModelInputFilter.of(args -> json("not-an-object"));

        var failure = assertThrows(UserError.class, () -> FilterApplication.apply(
                Agent.builder("a").build(), filter, null, List.of(user("x")), null));

        assertTrue(failure.getMessage().contains("input array"));
    }

    @Test
    void aThrowingFilterPropagatesItsFailure() {
        var filter = CallModelInputFilter.of(args -> {
            throw new IllegalStateException("boom");
        });

        var failure = assertThrows(IllegalStateException.class, () -> FilterApplication.apply(
                Agent.builder("a").build(), filter, null, List.of(user("x")), null));
        assertEquals("boom", failure.getMessage());
    }

    @Test
    void theRunnerSendsTheFilteredPayload() {
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .instructions("system prompt")
                .callModelInputFilter(CallModelInputFilter.of(args -> {
                    var payload = (com.fasterxml.jackson.databind.node.ObjectNode) args.modelData().deepCopy();
                    var input = payload.putArray("input");
                    input.addObject().put("kind", "USER").putNull("id").putNull("name")
                            .put("data", "rewritten");
                    payload.put("instructions", "filtered prompt");
                    return payload;
                }))
                .model(request -> {
                    requests.add(request);
                    return Model.Response.text("done");
                })
                .build();
        var runner = new Runner(List.of(agent));

        var result = runner.run("writer", "original");

        assertInstanceOf(Runner.Completed.class, result);
        assertEquals("filtered prompt", requests.get(0).instructions());
        assertEquals(1, requests.get(0).history().size());
        assertEquals("rewritten", requests.get(0).history().get(0).data().asText(),
                "the model receives what the filter produced, not the prepared input");
    }

    @Test
    void anUnfilteredAgentStillSendsItsInstructions() {
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer").instructions("system prompt").model(request -> {
            requests.add(request);
            return Model.Response.text("done");
        }).build();

        new Runner(List.of(agent)).run("writer", "hello");

        assertEquals("system prompt", requests.get(0).instructions());
        assertEquals("hello", requests.get(0).history().get(0).data().asText());
    }

    @Test
    void theFilterSeesTheCallerContextValue() {
        var contexts = new ArrayList<Object>();
        var agent = Agent.builder("writer")
                .callModelInputFilter(CallModelInputFilter.of(args -> {
                    contexts.add(args.context());
                    return args.modelData();
                }))
                .model(request -> Model.Response.text("done"))
                .build();

        new Runner(List.of(agent)).run("writer", "hello");
        new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("hello")),
                Runner.Options.defaults().context("tenant-ctx"));

        assertNull(contexts.get(0));
        assertEquals("tenant-ctx", contexts.get(1));
    }
}
