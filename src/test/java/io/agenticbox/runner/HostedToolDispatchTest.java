package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.tools.hosted.Computer;
import io.agenticbox.tools.hosted.ComputerAction;
import io.agenticbox.tools.hosted.ComputerTool;
import io.agenticbox.tools.hosted.RunContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins hosted-tool registration and dispatch: a {@code computer_call} emitted by the model runs the
 * configured {@link ComputerTool} and its {@code computer_call_result} reaches the next model turn.
 */
class HostedToolDispatchTest {

    /** A computer that records every call so the test can assert the dispatch order. */
    private static final class FakeComputer implements Computer {
        final List<String> actions = new ArrayList<>();

        @Override public void initRun(RunContext runContext) {
            actions.add("init:" + runContext.callId());
        }
        @Override public String screenshot(RunContext runContext) {
            actions.add("screenshot");
            return "ZmFrZQ==";
        }
        @Override public void click(int x, int y, Button button, RunContext runContext) {
            actions.add("click:" + x + "," + y + "," + button);
        }
        @Override public void doubleClick(int x, int y, RunContext runContext) {
            actions.add("double_click:" + x + "," + y);
        }
        @Override public void scroll(int x, int y, int scrollX, int scrollY, RunContext runContext) {
            actions.add("scroll:" + x + "," + y + "," + scrollX + "," + scrollY);
        }
        @Override public void type(String text, RunContext runContext) {
            actions.add("type:" + text);
        }
        @Override public void wait(RunContext runContext) {
            actions.add("wait");
        }
        @Override public void move(int x, int y, RunContext runContext) {
            actions.add("move:" + x + "," + y);
        }
        @Override public void keypress(List<String> keys, RunContext runContext) {
            actions.add("keypress:" + String.join("+", keys));
        }
        @Override public void drag(List<ComputerAction.Point> path, RunContext runContext) {
            actions.add("drag:" + path.size());
        }
    }

    private static Model.Item protocolItem(Object payload) {
        return new Model.Item(Model.Kind.OTHER, null, null, Agent.json(payload));
    }

    @Test
    void aComputerCallRunsTheConfiguredComputerAndFeedsTheOutputBack() {
        var computer = new FakeComputer();
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .action(ComputerTool.computerTool(computer))
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(List.of(protocolItem(Map.of(
                                "type", "computer_call",
                                "callId", "cu_1",
                                "status", "completed",
                                "action", Map.of("type", "click", "x", 1, "y", 2, "button", "left"))))
                                , new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("writer", "start"));

        assertEquals(List.of("init:null", "click:1,2,LEFT", "screenshot"), computer.actions);
        assertEquals(2, requests.size(), "the run must ask the model again after the hosted call");
        var output = requests.get(1).history().stream()
                .map(ItemBridge::protocolJson)
                .filter(json -> "computer_call_result".equals(json.path("type").asText()))
                .findFirst().orElseThrow();
        assertEquals("cu_1", output.path("callId").asText());
        assertEquals("ZmFrZQ==", output.path("output").path("data").asText());
        assertEquals("done", completed.finalOutput().asText());
    }

    @Test
    void batchedComputerActionsRunInOrderWithOneScreenshot() {
        var computer = new FakeComputer();
        var turns = new ArrayList<Integer>();
        var agent = Agent.builder("writer")
                .action(ComputerTool.computerTool(computer))
                .model(request -> {
                    turns.add(turns.size());
                    if (turns.size() == 1) {
                        return new Model.Response(List.of(protocolItem(Map.of(
                                "type", "computer_call",
                                "callId", "cu_2",
                                "status", "completed",
                                "actions", List.of(
                                        Map.of("type", "move", "x", 3, "y", 4),
                                        Map.of("type", "wait"),
                                        Map.of("type", "screenshot"))))), new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();

        new Runner(List.of(agent)).run("writer", "start");

        assertEquals(List.of("init:null", "move:3,4", "wait", "screenshot"), computer.actions);
    }

    @Test
    void aHostedCallWithoutItsToolFailsWithTheReferenceMessage() {
        var requests = new ArrayList<Model.Request>();
        var agent = Agent.builder("writer")
                .model(request -> {
                    requests.add(request);
                    if (requests.size() == 1) {
                        return new Model.Response(List.of(protocolItem(Map.of(
                                "type", "computer_call",
                                "callId", "cu_3",
                                "action", Map.of("type", "wait")))), new Model.Usage(1, 0, 0));
                    }
                    return Model.Response.text("done");
                })
                .build();

        var failure = assertThrows(ModelBehaviorException.class,
                () -> new Runner(List.of(agent)).run("writer", "start"));
        assertTrue(failure.getMessage().contains("without a computer tool"), failure.getMessage());
    }
}
