package io.agenticbox.runner;

import static io.agenticbox.Agent.json;
import static io.agenticbox.Model.Response.call;
import static io.agenticbox.Model.Response.of;
import static io.agenticbox.Model.Response.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.model.ModelSettings;
import io.agenticbox.run.AgentToolResumeStateOptions;
import io.agenticbox.run.AgentToolRunOptions;
import io.agenticbox.run.PartialRunConfig;
import io.agenticbox.runner.RunErrorHandlerResult;
import io.agenticbox.runner.RunErrorHandlers;
import io.agenticbox.tool.ToolCallDetails;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Covers the nested agent-tool options that previously had no wiring: {@code runConfig},
 * {@code runOptions} (context, maxTurns, errorHandlers), {@code resumeState}, detailed tool
 * handlers and {@code AgentToolOutputData.agentToolInvocation}.
 */
class AgentToolOptionsRunConfigTest {

    @Test
    void runConfigModelAndModelSettingsApplyToTheNestedAgentRun() {
        var resolvedNames = Collections.synchronizedList(new ArrayList<String>());
        var innerRequests = Collections.synchronizedList(new ArrayList<Model.Request>());
        Model.Provider provider = name -> {
            resolvedNames.add(name);
            return request -> {
                if ("inner".equals(request.agent())) {
                    innerRequests.add(request);
                    return text("inner-reply");
                }
                return text("unexpected:" + name);
            };
        };
        var inner = Agent.builder("inner").build();
        var tool = inner.asTool(Agent.AsToolOptions.builder()
                .runConfig(PartialRunConfig.builder()
                        .model("nested-model")
                        .modelSettings(ModelSettings.builder().temperature(0.4).build())
                        .build())
                .build());
        var outer = Agent.builder("outer")
                .action(tool)
                .model(request -> request.history().size() == 1
                        ? of(call("nested-call", "inner", json(Map.of("input", "hello"))))
                        : text("outer:" + request.history().get(2).data().asText()))
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(outer, inner), provider, "fallback-model",
                        new Runner.Retry(1, failure -> false), null)
                        .run("outer", "go"));

        assertTrue(resolvedNames.contains("nested-model"), resolvedNames::toString);
        assertEquals("outer:inner-reply", completed.finalOutput().asText());
        assertEquals(1, innerRequests.size());
        assertEquals(0.4, innerRequests.get(0).settings().path("temperature").asDouble(), 1e-9);
    }

    @Test
    void runOptionsContextOverridesTheNestedContextOnly() {
        var outerSeen = new AtomicReference<Object>();
        var innerSeen = new AtomicReference<Object>();
        var inner = Agent.builder("inner")
                .action(new Agent.Tool(new Model.ToolSpec("who", "who", Agent.objectSchema()),
                        (context, args) -> {
                            innerSeen.set(context.context());
                            return json(String.valueOf(context.context()));
                        }))
                .model(request -> request.history().size() == 1
                        ? of(call("who-1", "who", json(Map.of())))
                        : text("nested:" + request.history().get(2).data().asText()))
                .build();
        var tool = inner.asTool(Agent.AsToolOptions.builder()
                .runOptions(AgentToolRunOptions.builder().context("nested-ctx").build())
                .build());
        var outer = Agent.builder("outer")
                .action(tool)
                .action(new Agent.Tool(new Model.ToolSpec("observe", "observe", Agent.objectSchema()),
                        (context, args) -> {
                            outerSeen.set(context.context());
                            return json("ok");
                        }))
                .model(request -> {
                    if (request.history().size() == 1) {
                        return of(call("observe-1", "observe", json(Map.of())));
                    }
                    if (request.history().size() == 3) {
                        return of(call("nested-call", "inner", json(Map.of("input", "hello"))));
                    }
                    return text("outer:" + request.history().get(4).data().asText());
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(outer, inner))
                        .run("outer", List.of(Model.Item.user("go")),
                                Runner.Options.defaults().context("parent-ctx")));

        assertEquals("parent-ctx", outerSeen.get());
        assertEquals("nested-ctx", innerSeen.get());
        assertEquals("outer:nested:nested-ctx", completed.finalOutput().asText());
    }

    @Test
    void runOptionsMaxTurnsAndErrorHandlersApplyToTheNestedRun() {
        var innerCalls = new ArrayList<String>();
        var inner = Agent.builder("inner")
                .model(request -> {
                    innerCalls.add("called");
                    return text("should not run");
                })
                .build();
        var tool = inner.asTool(Agent.AsToolOptions.builder()
                .runOptions(AgentToolRunOptions.builder()
                        .maxTurns(0)
                        .errorHandlers(RunErrorHandlers.builder()
                                .maxTurns(input -> RunErrorHandlerResult.of(json("handled output")))
                                .build())
                        .build())
                .build());
        var outer = Agent.builder("outer")
                .action(tool)
                .model(request -> request.history().size() == 1
                        ? of(call("nested-call", "inner", json(Map.of("input", "hello"))))
                        : text("outer:" + request.history().get(2).data().asText()))
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(outer, inner)).run("outer", "go"));

        assertEquals(List.of(), innerCalls, "the nested turn budget of 0 admits no model call");
        assertEquals("outer:handled output", completed.finalOutput().asText());
    }

    @Test
    void detailedHandlerReceivesToolCallAndSignalAndNestedFrameParentConfig() {
        var outerDetails = new AtomicReference<ToolCallDetails>();
        var nestedDetails = new AtomicReference<ToolCallDetails>();
        var nestedParentConfig = new AtomicReference<PartialRunConfig>();
        var inner = Agent.builder("inner")
                .action(new Agent.Tool(new Model.ToolSpec("secret", "secret", Agent.objectSchema()),
                        (Agent.DetailedHandler) (context, args, details) -> {
                            nestedDetails.set(details);
                            nestedParentConfig.set(
                                    io.agenticbox.run.AgentToolRunConfig
                                            .getAgentToolParentRunConfigFromDetails(details));
                            return json("ok");
                        }))
                .model(request -> request.history().size() == 1
                        ? of(call("secret-1", "secret", json(Map.of())))
                        : text("done"))
                .build();
        var tool = inner.asTool(Agent.AsToolOptions.builder()
                .runConfig(PartialRunConfig.builder().model("child-model").build())
                .build());
        var outer = Agent.builder("outer")
                .action(tool)
                .action(new Agent.Tool(new Model.ToolSpec("probe", "probe", Agent.objectSchema()),
                        (Agent.DetailedHandler) (context, args, details) -> {
                            outerDetails.set(details);
                            return json("ok");
                        }))
                .model(request -> {
                    if (request.history().size() == 1) {
                        return of(call("probe-1", "probe", json(Map.of())));
                    }
                    if (request.history().size() == 3) {
                        return of(call("nested-call", "inner", json(Map.of("input", "hello"))));
                    }
                    return text("done");
                })
                .build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(outer, inner)).run("outer", "go"));

        assertNotNull(outerDetails.get());
        assertEquals("probe-1", outerDetails.get().toolCall().id());
        assertEquals("probe", outerDetails.get().toolCall().name());
        assertNotNull(outerDetails.get().signal());
        assertNotNull(nestedDetails.get());
        assertEquals("secret-1", nestedDetails.get().toolCall().id());
        assertNotNull(nestedDetails.get().signal());
        assertEquals("child-model", nestedParentConfig.get().model());
    }

    @Test
    void restoredNestedFrameKeepsItsRunConfigAndContextOverride() {
        var resolvedNames = Collections.synchronizedList(new ArrayList<String>());
        Model.Provider provider = name -> {
            resolvedNames.add(name);
            return request -> {
                boolean hasWorkResult = request.history().stream()
                        .anyMatch(item -> item.kind() == Model.Kind.TOOL_RESULT);
                return hasWorkResult
                        ? text("inner-final")
                        : of(call("work-1", "work", json(Map.of("text", "payload"))));
            };
        };
        var workContext = new AtomicReference<Object>();
        var inner = Agent.builder("inner")
                .action(new Agent.Tool(new Model.ToolSpec("work", "work", Agent.objectSchema()),
                        (context, args) -> {
                            workContext.set(context.context());
                            return json("approved");
                        },
                        (context, args) -> true,
                        null, null, null))
                .build();
        var tool = inner.asTool(Agent.AsToolOptions.builder()
                .runConfig(PartialRunConfig.builder().model("nested-model").build())
                .runOptions(AgentToolRunOptions.builder().context("nested-ctx").build())
                .resumeState(new AgentToolResumeStateOptions(
                        AgentToolResumeStateOptions.ContextStrategy.REPLACE))
                .build());
        var outer = Agent.builder("outer")
                .action(tool)
                .model(request -> request.history().size() == 1
                        ? of(call("nested-call", "inner", json(Map.of("input", "hello"))))
                        : text("outer:" + request.history().get(2).data().asText()))
                .build();
        var runner = new Runner(List.of(outer, inner), provider, "fallback-model",
                new Runner.Retry(1, failure -> false), null);

        var paused = assertInstanceOf(Runner.Paused.class, runner.run("outer", "go"));
        var completed = assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), true));

        assertEquals("outer:inner-final", completed.finalOutput().asText());
        assertEquals("nested-ctx", workContext.get());
        assertTrue(resolvedNames.stream().filter("nested-model"::equals).count() >= 2,
                resolvedNames::toString);
    }

    @Test
    void outputExtractorSeesTheAgentToolInvocationAndResumeOptionsAreAccepted() {
        var seenInvocation = new AtomicReference<Agent.AgentToolInvocation>();
        var inner = Agent.builder("inner").model(request -> text("inner done")).build();
        var tool = inner.asTool(Agent.AsToolOptions.builder()
                .resumeState(new AgentToolResumeStateOptions(
                        AgentToolResumeStateOptions.ContextStrategy.MERGE))
                .customOutputExtractor(data -> {
                    seenInvocation.set(data.agentToolInvocation());
                    return json("inv:" + data.agentToolInvocation().toolName()
                            + ":" + data.agentToolInvocation().toolCallId());
                })
                .build());
        assertEquals(AgentToolResumeStateOptions.ContextStrategy.MERGE,
                tool.resumeState().contextStrategy());
        var outer = Agent.builder("outer")
                .action(tool)
                .model(request -> request.history().size() == 1
                        ? of(call("nested-1", "inner", json(Map.of("input", "hi"))))
                        : text("outer:" + request.history().get(2).data().asText()))
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(outer, inner)).run("outer", "go"));

        assertNotNull(seenInvocation.get());
        assertEquals("inner", seenInvocation.get().toolName());
        assertEquals("nested-1", seenInvocation.get().toolCallId());
        assertEquals("hi", seenInvocation.get().toolArguments().path("input").asText());
        assertEquals("outer:inv:inner:nested-1", completed.finalOutput().asText());
    }
}
