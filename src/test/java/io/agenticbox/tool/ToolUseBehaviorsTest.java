package io.agenticbox.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Cancellation;
import io.agenticbox.Model;
import io.agenticbox.items.RunToolApprovalItem;
import io.agenticbox.items.RunToolCallOutputItem;
import io.agenticbox.types.ModelItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tool-use finalization, mirroring checkForFinalOutputFromTools in toolExecution.ts. */
class ToolUseBehaviorsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Agent AGENT = Agent.builder("test").build();

    private static final Agent.Context CONTEXT =
            new Agent.Context("run", "agent", "call", new Cancellation());

    private static Agent.Tool tool(String name) {
        return new Agent.Tool(new Model.ToolSpec(name, "", JSON.createObjectNode()), (ctx, args) -> {
            throw new UnsupportedOperationException();
        }, null, null, null, null, Agent.ToolOptions.DEFAULT);
    }

    private static FunctionToolResult.FunctionOutput output(String name, String text) {
        var raw = new ModelItem.FunctionCallResultItem(null, name, null, "call-" + name, null,
                null, JSON.getNodeFactory().textNode(text), null);
        var runItem = new RunToolCallOutputItem(raw, AGENT, text);
        return new FunctionToolResult.FunctionOutput(tool(name), JSON.getNodeFactory()
                .textNode(text), runItem, List.of());
    }

    @Test
    void anEmptyBatchNeverFinalizes() {
        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT, List.of(),
                ToolUseBehaviors.stopOnFirstTool(), List.of());

        assertInstanceOf(ToolsToFinalOutputResult.NotFinal.class, result);
        assertFalse(result.isFinalOutput());
        assertNull(result.isInterrupted());
    }

    @Test
    void pendingApprovalsInterruptBeforeAnyBehaviorRuns() {
        var approval = new RunToolApprovalItem(new ModelItem.FunctionCallItem(null, "c1",
                "tool", null, null, "{}", null, null), AGENT);
        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(new FunctionToolResult.FunctionApproval(tool("tool"), approval)),
                ToolUseBehaviors.stopOnFirstTool(), List.of());

        var interrupted = assertInstanceOf(ToolsToFinalOutputResult.Interrupted.class, result);
        assertEquals(1, interrupted.interruptions().size());
        assertTrue(interrupted.isInterrupted());
        assertFalse(interrupted.isFinalOutput());
    }

    @Test
    void nestedInterruptionsAreCollectedFromOutputs() {
        var nested = new RunToolApprovalItem(new ModelItem.FunctionCallItem(null, "c2",
                "tool", null, null, "{}", null, null), AGENT);
        var raw = new ModelItem.FunctionCallResultItem(null, "tool", null, "call-tool", null,
                null, JSON.getNodeFactory().textNode("done"), null);
        var withNested = new FunctionToolResult.FunctionOutput(tool("tool"),
                JSON.getNodeFactory().textNode("done"),
                new RunToolCallOutputItem(raw, AGENT, "done"), List.of(nested));

        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT, List.of(withNested),
                ToolUseBehaviors.runLlmAgain(), List.of());

        assertInstanceOf(ToolsToFinalOutputResult.Interrupted.class, result);
    }

    @Test
    void runLlmAgainNeverFinalizes() {
        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(output("lookup", "value")), ToolUseBehaviors.runLlmAgain(), List.of());

        assertInstanceOf(ToolsToFinalOutputResult.NotFinal.class, result);
    }

    @Test
    void stopOnFirstToolUsesTheFirstFunctionOutput() {
        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(output("first", "one"), output("second", "two")),
                ToolUseBehaviors.stopOnFirstTool(), List.of());

        assertEquals("one", assertInstanceOf(ToolsToFinalOutputResult.Final.class, result).output());
        assertTrue(result.isFinalOutput());
    }

    @Test
    void stopAtToolNamesMatchesByName() {
        var behavior = ToolUseBehaviors.stopAtToolNames(List.of("stop_here"));
        var notMatching = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(output("other", "value")), behavior, List.of());
        assertInstanceOf(ToolsToFinalOutputResult.NotFinal.class, notMatching);

        var matching = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(output("other", "value"), output("stop_here", "stop value")),
                behavior, List.of());
        assertEquals("stop value",
                assertInstanceOf(ToolsToFinalOutputResult.Final.class, matching).output());
    }

    @Test
    void structuredOutputsAreStringified() {
        var structured = JSON.createObjectNode().put("k", "v");
        var raw = new ModelItem.FunctionCallResultItem(null, "json", null, "call-json", null,
                null, structured, null);
        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(new FunctionToolResult.FunctionOutput(tool("json"),
                        structured, new RunToolCallOutputItem(raw, AGENT, structured), List.of())),
                ToolUseBehaviors.stopOnFirstTool(), List.of());

        var finalResult = assertInstanceOf(ToolsToFinalOutputResult.Final.class, result);
        assertTrue(finalResult.output().contains("\"k\""), finalResult.output());
    }

    @Test
    void customBehaviorsAreInvoked() {
        var result = ToolUseBehaviors.checkForFinalOutput(CONTEXT,
                List.of(output("lookup", "value")),
                (context, results) -> new ToolsToFinalOutputResult.Final("custom"), List.of());

        assertEquals("custom", assertInstanceOf(ToolsToFinalOutputResult.Final.class, result).output());
    }

    @Test
    void flagsMapToTheDeclarativeBehaviors() {
        assertInstanceOf(ToolsToFinalOutputResult.NotFinal.class,
                ToolUseBehaviors.fromFlag("run_llm_again").check(CONTEXT,
                        List.of(output("a", "b"))));
        assertEquals(ToolUseBehaviors.STOP_ON_FIRST_TOOL,
                ToolUseBehaviors.fromFlag("stop_on_first_tool").check(CONTEXT,
                        List.of(output("a", "b"))) instanceof ToolsToFinalOutputResult.Final
                        ? ToolUseBehaviors.STOP_ON_FIRST_TOOL : null);
        assertThrows(IllegalArgumentException.class, () -> ToolUseBehaviors.fromFlag("nope"));
        assertThrows(IllegalArgumentException.class,
                () -> ToolUseBehaviors.stopAtToolNames(List.of()));
    }

    @Test
    void interruptionsRequireAtLeastOneItem() {
        assertThrows(IllegalArgumentException.class,
                () -> new ToolsToFinalOutputResult.Interrupted(List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new ToolsToFinalOutputResult.Final(null));
    }
}
