package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.error.UserError;
import io.agenticbox.tools.hosted.Computer;
import io.agenticbox.tools.hosted.ComputerAction;
import io.agenticbox.tools.hosted.ComputerProvider;
import io.agenticbox.tools.hosted.ComputerTool;
import io.agenticbox.tools.hosted.RunContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Ports {@code computerToolIsolation.test.ts}: a computer provider is resolved once per run
 * context, initialized once per run, disposed at run end, and its display metadata travels in
 * the serialized tool definition.
 */
class ComputerToolLifecycleTest {

    private static final class FakeComputer implements Computer {
        final String label;
        final List<String> actions = Collections.synchronizedList(new ArrayList<>());
        Environment environment;
        Dimensions dimensions;

        FakeComputer(String label) {
            this.label = label;
        }

        @Override public Environment environment() { return environment; }
        @Override public Dimensions dimensions() { return dimensions; }
        @Override public void initRun(RunContext runContext) { actions.add("init"); }
        @Override public String screenshot(RunContext runContext) {
            actions.add("screenshot");
            return "data:" + label;
        }
        @Override public void click(int x, int y, Button button, RunContext runContext) {
            actions.add("click");
        }
        @Override public void doubleClick(int x, int y, RunContext runContext) { actions.add("doubleClick"); }
        @Override public void scroll(int x, int y, int scrollX, int scrollY, RunContext runContext) { }
        @Override public void type(String text, RunContext runContext) { actions.add("type:" + text); }
        @Override public void wait(RunContext runContext) { }
        @Override public void move(int x, int y, RunContext runContext) { }
        @Override public void keypress(List<String> keys, RunContext runContext) { }
        @Override public void drag(List<ComputerAction.Point> path, RunContext runContext) { }
    }

    private static Model.Item protocolItem(Object payload) {
        return new Model.Item(Model.Kind.OTHER, null, null, Agent.json(payload));
    }

    private static Model.Response computerCall(String callId, String text) {
        return new Model.Response(List.of(protocolItem(Map.of(
                "type", "computer_call",
                "callId", callId,
                "status", "completed",
                "action", Map.of("type", "type", "text", text)))), new Model.Usage(1, 0, 0));
    }

    @Test
    void reusesOneComputerAcrossCallsInitializesOnceAndDisposesAtRunEnd() {
        var created = new AtomicInteger();
        var disposed = new AtomicInteger();
        var computers = new IdentityHashMap<String, FakeComputer>();
        ComputerProvider provider = ComputerProvider.of(runContext -> {
            created.incrementAndGet();
            var computer = new FakeComputer(String.valueOf(runContext.context()));
            computer.environment = Computer.Environment.UBUNTU;
            computer.dimensions = new Computer.Dimensions(800, 600);
            computers.put(String.valueOf(runContext.context()), computer);
            return computer;
        }, (runContext, computer) -> disposed.incrementAndGet());

        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .action(ComputerTool.computerTool(
                        io.agenticbox.tools.hosted.ComputerToolOptions.builder()
                                .computerProvider(provider).build()))
                .model(request -> {
                    requests.add(request);
                    return switch (requests.size()) {
                        case 1 -> computerCall("cu_1", "first");
                        case 2 -> computerCall("cu_2", "second");
                        default -> Model.Response.text("done");
                    };
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", List.of(Model.Item.user("start")),
                        Runner.Options.defaults().context("first")));

        assertEquals(1, created.get(), "the provider resolves once per run");
        assertEquals(1, disposed.get(), "the computer is disposed once when the run ends");
        var computer = computers.get("first");
        assertEquals(List.of("init", "type:first", "screenshot", "type:second", "screenshot"),
                computer.actions);
        assertEquals("done", completed.finalOutput().asText());
        var computerDefinition = requests.get(0).tools().stream()
                .filter(tool -> tool.name().equals("computer_use_preview"))
                .findFirst().orElseThrow().providerData();
        assertEquals("computer", computerDefinition.path("type").asText());
        assertEquals("ubuntu", computerDefinition.path("environment").asText());
        assertEquals(800, computerDefinition.path("dimensions").get(0).asInt());
        assertEquals(600, computerDefinition.path("dimensions").get(1).asInt());
    }

    @Test
    void overlappingRunsResolveAndDisposePerRunContextWithoutSharing() throws Exception {
        var first = new FakeComputer("first");
        var second = new FakeComputer("second");
        var closed = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
        var created = new AtomicInteger();
        var disposed = new AtomicInteger();
        var firstDisposed = new CountDownLatch(1);
        var secondDisposed = new CountDownLatch(1);
        ComputerProvider provider = ComputerProvider.of(runContext -> {
            created.incrementAndGet();
            var computer = "first".equals(runContext.context()) ? first : second;
            if (computer == second) {
                computer.environment = Computer.Environment.UBUNTU;
                computer.dimensions = new Computer.Dimensions(1280, 720);
            }
            return computer;
        }, (runContext, computer) -> {
            disposed.incrementAndGet();
            closed.add(computer);
            if (computer == second) secondDisposed.countDown();
            else firstDisposed.countDown();
        });

        var ready = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var firstAgent = Agent.builder("First")
                .action(ComputerTool.computerTool(
                        io.agenticbox.tools.hosted.ComputerToolOptions.builder()
                                .computerProvider(provider).build()))
                .model(request -> {
                    if (!request.history().stream().anyMatch(item ->
                            item.kind() == Model.Kind.OTHER
                                    && "computer_call_result".equals(
                                            ItemBridge.protocolJson(item).path("type").asText()))) {
                        return computerCall("call-first", "first");
                    }
                    try {
                        ready.countDown();
                        assertTrue(release.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException interrupted) {
                        throw new RuntimeException(interrupted);
                    }
                    return Model.Response.text("done-first");
                })
                .build();
        var secondAgent = Agent.builder("Second")
                .action(ComputerTool.computerTool(
                        io.agenticbox.tools.hosted.ComputerToolOptions.builder()
                                .computerProvider(provider).build()))
                .model(request -> {
                    if (!request.history().stream().anyMatch(item ->
                            item.kind() == Model.Kind.OTHER
                                    && "computer_call_result".equals(
                                            ItemBridge.protocolJson(item).path("type").asText()))) {
                        return computerCall("call-second", "second");
                    }
                    return Model.Response.text("done-second");
                })
                .build();

        var pool = Executors.newFixedThreadPool(2);
        try {
            var firstFuture = pool.submit(() ->
                    new Runner(List.of(firstAgent)).run("First", List.of(Model.Item.user("act")),
                            Runner.Options.defaults().context("first")));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            var secondResult = pool.submit(() ->
                    new Runner(List.of(secondAgent)).run("Second", List.of(Model.Item.user("act")),
                            Runner.Options.defaults().context("second")));
            var completedSecond = assertInstanceOf(Runner.Completed.class,
                    secondResult.get(10, TimeUnit.SECONDS));
            assertEquals("done-second", completedSecond.finalOutput().asText());
            assertTrue(secondDisposed.await(5, TimeUnit.SECONDS));
            assertEquals(Set.of(second), closed, "the second run disposed only its own computer");
            assertFalse(closed.contains(first), "the still-running first run keeps its computer");
            release.countDown();
            var completedFirst = assertInstanceOf(Runner.Completed.class,
                    firstFuture.get(10, TimeUnit.SECONDS));
            assertEquals("done-first", completedFirst.finalOutput().asText());
            assertTrue(firstDisposed.await(5, TimeUnit.SECONDS));
            assertEquals(Set.of(first, second), closed);
            assertEquals(2, created.get());
            assertEquals(2, disposed.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aProviderReturningNullFailsWithTheReferenceMessage() {
        ComputerProvider provider = runContext -> null;
        var agent = Agent.builder("writer")
                .action(ComputerTool.computerTool(
                        io.agenticbox.tools.hosted.ComputerToolOptions.builder()
                                .computerProvider(provider).build()))
                .model(request -> Model.Response.text("done"))
                .build();

        var failure = assertThrows(UserError.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));
        assertEquals("The computer tool did not provide a computer instance.", failure.getMessage());
    }

    @Test
    void disposeFailureDoesNotFailTheRun() {
        var agent = Agent.builder("writer")
                .action(ComputerTool.computerTool(
                        io.agenticbox.tools.hosted.ComputerToolOptions.builder()
                                .computerProvider(ComputerProvider.of(
                                        runContext -> new FakeComputer("x"),
                                        (runContext, computer) -> {
                                            throw new IllegalStateException("dispose boom");
                                        }))
                                .build()))
                .model(request -> Model.Response.text("done"))
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));
        assertEquals("done", completed.finalOutput().asText());
    }
}
