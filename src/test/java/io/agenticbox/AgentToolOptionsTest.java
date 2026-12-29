package io.agenticbox;

import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AgentToolOptionsTest {
    @Test
    void customInputBuilderAndOutputExtractorAreApplied() {
        var parentCalls = new AtomicInteger();
        var seenChildInput = new AtomicReference<String>();
        var seenArguments = new AtomicReference<String>();
        var toolResult = new AtomicReference<Model.Item>();
        var child = Agent.builder("draft")
                .model(request -> {
                    request.history().stream()
                            .filter(item -> item.kind() == Model.Kind.USER)
                            .reduce((first, second) -> second)
                            .ifPresent(item -> seenChildInput.set(item.data().asText()));
                    return text("raw child output");
                })
                .build();
        var tool = child.asTool(Agent.AsToolOptions.builder()
                .toolName("draft_tool")
                .inputBuilder(input -> {
                    seenArguments.set(input.arguments().toString());
                    return "built child input";
                })
                .customOutputExtractor(output -> {
                    assertEquals("draft", output.agent().name());
                    return Agent.json("extracted:" + output.output().asText());
                })
                .build());
        var parent = Agent.builder("coordinator")
                .action(tool)
                .model(request -> {
                    if (parentCalls.incrementAndGet() == 1) {
                        return Model.Response.of(call("child-call", "draft_tool",
                                Agent.json(Map.of("input", "original"))));
                    }
                    request.history().stream()
                            .filter(item -> item.kind() == Model.Kind.TOOL_RESULT)
                            .reduce((first, second) -> second)
                            .ifPresent(toolResult::set);
                    return text("parent done");
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(parent, child)).run("coordinator", "start"));

        assertEquals("parent done", completed.finalOutput().asText());
        assertEquals("{\"input\":\"original\"}", seenArguments.get());
        assertEquals("built child input", seenChildInput.get());
        assertNotNull(toolResult.get());
        assertEquals("extracted:raw child output", toolResult.get().data().asText());
    }
}
