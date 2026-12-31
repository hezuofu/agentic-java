package io.agenticbox.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Agent;
import io.agenticbox.Cancellation;
import io.agenticbox.Model;
import io.agenticbox.items.RunItemBase;
import io.agenticbox.items.RunToolCallOutputItem;
import io.agenticbox.runner.TerminalToolFinalizationCapture;
import io.agenticbox.state.PendingSessionWrite;
import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The finalization decision with its terminal producer, plus the capture step that turns a producer
 * into {@code terminalToolFinalization}.
 */
class ToolUseFinalizationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Agent AGENT = Agent.builder("test").build();
    private static final Agent.Context CONTEXT =
            new Agent.Context("run", "agent", "call", new Cancellation());

    private static Agent.Tool tool(String name) {
        return new Agent.Tool(new Model.ToolSpec(name, "", JSON.createObjectNode()), (ctx, args) -> {
            throw new UnsupportedOperationException();
        }, null, null, null, null, Agent.ToolOptions.DEFAULT);
    }

    private static FunctionToolResult.FunctionOutput output(String name, String callId, String text) {
        return output(name, callId, text, null, null);
    }

    private static FunctionToolResult.FunctionOutput output(String name, String callId, String text,
                                                            String status,
                                                            ModelItem.ToolCaller caller) {
        var raw = new ModelItem.FunctionCallResultItem(null, name, null, callId, status, caller,
                JSON.getNodeFactory().textNode(text), null);
        var runItem = new RunToolCallOutputItem(raw, AGENT, text);
        return new FunctionToolResult.FunctionOutput(tool(name),
                JSON.getNodeFactory().textNode(text), runItem, List.of());
    }

    private static final class Recorder implements ToolUseBehaviors.TerminalProducerRecorder {
        final List<ToolUseBehaviors.TerminalProducer> producers = new ArrayList<>();
        int clears;

        @Override
        public void record(ToolUseBehaviors.TerminalProducer producer) {
            producers.add(producer);
        }

        @Override
        public void clear() {
            clears++;
            producers.clear();
        }
    }

    @Test
    void programOwnedResultsCannotEndTheRun() {
        var program = output("code", "call-code", "program text", ModelItem.STATUS_COMPLETED,
                new ModelItem.ToolCaller.Program("p1"));
        var recorder = new Recorder();

        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(program, output("lookup", "call-lookup", "human text")),
                ToolUseBehaviors.stopOnFirstTool(), List.of(), recorder);

        assertEquals("human text",
                assertInstanceOf(ToolsToFinalOutputResult.Final.class, result).output());
        assertEquals(1, recorder.producers.size());
        assertEquals(List.of("call-lookup"), recorder.producers.get(0).resultCallIds());
        assertEquals("call-lookup", recorder.producers.get(0).selectedCallId());
    }

    @Test
    void aBatchOfProgramResultsNeverFinalizes() {
        var program = output("code", "call-code", "program text", ModelItem.STATUS_COMPLETED,
                new ModelItem.ToolCaller.Program("p1"));

        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT, List.of(program),
                ToolUseBehaviors.stopOnFirstTool(), List.of());

        assertInstanceOf(ToolsToFinalOutputResult.NotFinal.class, result);
    }

    @Test
    void anIncompleteFunctionResultKeepsTheModelRunning() {
        var recorder = new Recorder();

        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(output("lookup", "call-lookup", "partial", ModelItem.STATUS_INCOMPLETE, null)),
                ToolUseBehaviors.stopOnFirstTool(), List.of(), recorder);

        assertInstanceOf(ToolsToFinalOutputResult.NotFinal.class, result);
        assertTrue(recorder.producers.isEmpty());
        assertEquals(1, recorder.clears);
    }

    @Test
    void stopOnFirstToolRecordsEveryResultCallId() {
        var recorder = new Recorder();

        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(output("first", "call-1", "one"), output("second", "call-2", "two")),
                ToolUseBehaviors.stopOnFirstTool(), List.of(), recorder);

        assertEquals("one", assertInstanceOf(ToolsToFinalOutputResult.Final.class, result).output());
        var producer = recorder.producers.get(0);
        assertEquals(List.of("call-1", "call-2"), producer.resultCallIds());
        assertEquals("call-1", producer.selectedCallId());
        assertEquals("one", producer.finalOutput());
        assertEquals(ToolUseBehaviors.STOP_ON_FIRST_TOOL, producer.behavior().kind());
    }

    @Test
    void stopAtToolNamesRecordsOnlyTheSelectedCall() {
        var behavior = ToolUseBehaviors.stopAtToolNames(List.of("stop_here"));
        var recorder = new Recorder();

        ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(output("other", "call-a", "value"),
                        output("stop_here", "call-b", "stop value")),
                behavior, List.of(), recorder);

        var producer = recorder.producers.get(0);
        assertEquals(List.of("call-b"), producer.resultCallIds());
        assertEquals("call-b", producer.selectedCallId());
        assertEquals("stop value", producer.finalOutput());
        assertEquals(ToolUseBehaviors.STOP_AT_TOOL_NAMES, producer.behavior().kind());
    }

    @Test
    void aCustomBehaviorRecordsTheOutputWithoutASelection() {
        var recorder = new Recorder();
        var behavior = ToolUseBehaviors.custom((context, results) ->
                new ToolsToFinalOutputResult.Final("custom"));

        ToolUseBehaviors.checkForFinalOutput(CONTEXT, List.of(output("lookup", "call-1", "value")),
                behavior, List.of(), recorder);

        var producer = recorder.producers.get(0);
        assertEquals(List.of("call-1"), producer.resultCallIds());
        assertNull(producer.selectedCallId());
        assertEquals("custom", producer.finalOutput());
        assertEquals(ToolUseBehaviors.FUNCTION, producer.behavior().kind());
    }

    @Test
    void anInterruptionClearsTheProducerWithoutRecording() {
        var approval = new io.agenticbox.items.RunToolApprovalItem(
                new ModelItem.FunctionCallItem(null, "c1", "tool", null, null, "{}", null, null),
                AGENT);
        var recorder = new Recorder();

        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(new FunctionToolResult.FunctionApproval(tool("tool"), approval)),
                ToolUseBehaviors.stopOnFirstTool(), List.of(), recorder);

        assertInstanceOf(ToolsToFinalOutputResult.Interrupted.class, result);
        assertTrue(recorder.producers.isEmpty());
        assertEquals(1, recorder.clears);
    }

    @Test
    void captureResolvesTheSelectedItemByIdentity() {
        var first = output("first", "call-1", "one");
        var second = output("second", "call-2", "two");
        List<RunItemBase> generated = List.of(first.runItem(), second.runItem());
        var behavior = ToolUseBehaviors.stopOnFirstTool();

        var producer = new ToolUseBehaviors.TerminalProducer(behavior,
                List.of("call-1", "call-2"),
                List.of(first.runItem(), second.runItem()), "call-2", "two");

        PendingSessionWrite.TerminalToolFinalization captured =
                TerminalToolFinalizationCapture.capture(producer, generated, true);

        assertEquals("stop_on_first_tool", captured.behavior());
        assertEquals("call-2", captured.selectedCallId());
        assertEquals(1, captured.selectedGeneratedItemIndex());
        assertEquals("two", captured.finalOutput());
    }

    @Test
    void captureRefusesWhatItCannotOwn() {
        var only = output("first", "call-1", "one");
        var producer = new ToolUseBehaviors.TerminalProducer(ToolUseBehaviors.stopOnFirstTool(),
                List.of("call-1"), List.of(only.runItem()), "call-1", "one");

        // Not on the final-output step.
        assertNull(TerminalToolFinalizationCapture.capture(producer,
                List.of(only.runItem()), false));
        // The selected item is not among the generated items.
        assertNull(TerminalToolFinalizationCapture.capture(producer,
                List.of(output("other", "call-9", "nine").runItem()), true));
        // run_llm_again never owns a terminal finalization.
        var notFinal = new ToolUseBehaviors.TerminalProducer(ToolUseBehaviors.runLlmAgain(),
                List.of("call-1"), List.of(only.runItem()), "call-1", "one");
        assertNull(TerminalToolFinalizationCapture.capture(notFinal, List.of(only.runItem()), true));
    }

    @Test
    void aCustomBehaviorMayCaptureWithoutAnItemIndex() {
        var only = output("first", "call-1", "one");
        var producer = new ToolUseBehaviors.TerminalProducer(ToolUseBehaviors.custom(
                (context, results) -> new ToolsToFinalOutputResult.Final("custom")),
                List.of("call-1"), List.of(only.runItem()), null, "custom");

        var captured = TerminalToolFinalizationCapture.capture(producer, List.of(), true);

        assertEquals("function", captured.behavior());
        assertNull(captured.selectedCallId());
        assertNull(captured.selectedGeneratedItemIndex());
    }
}
