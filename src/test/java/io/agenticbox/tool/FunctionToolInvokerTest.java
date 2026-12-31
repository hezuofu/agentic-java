package io.agenticbox.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Cancellation;
import io.agenticbox.Model;
import io.agenticbox.RunException;
import io.agenticbox.error.ToolTimeoutException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Direct invocation, timeout and output validation, mirroring invokeFunctionTool in tool.ts. */
class FunctionToolInvokerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static Agent.Context context() {
        return new Agent.Context("run-1", "agent", "call-1", new Cancellation());
    }

    private static Agent.Tool tool(String name, Agent.Handler handler, Agent.ToolOptions options,
                                   JsonNode outputSchema) {
        return new Agent.Tool(new Model.ToolSpec(name, "", JSON.createObjectNode(), true, false,
                null, List.of(), null), handler, null, null, null, outputSchema, options);
    }

    private static JsonNode emptySchema() {
        return JSON.createObjectNode().put("type", "object");
    }

    @Test
    void runsTheHandlerAndReturnsItsOutput() throws Exception {
        var seen = JSON.createObjectNode().put("q", "value");
        var tool = tool("echo", (ctx, args) -> args, Agent.ToolOptions.DEFAULT, null);

        JsonNode output = FunctionToolInvoker.invoke(FunctionToolInvocation.of(tool, context(), seen));

        assertEquals(seen, output);
    }

    @Test
    void nullInputBecomesAJsonNull() throws Exception {
        var tool = tool("nullish", (ctx, args) -> JSON.createObjectNode().put("null", args.isNull()),
                Agent.ToolOptions.DEFAULT, null);

        JsonNode output = FunctionToolInvoker.invoke(
                new FunctionToolInvocation(tool, context(), null, null));

        assertTrue(output.get("null").booleanValue());
    }

    @Test
    void anErrorAsResultTimeoutBecomesTheDefaultMessage() throws Exception {
        var tool = tool("slow", (ctx, args) -> {
            Thread.sleep(5_000L);
            return JSON.createObjectNode();
        }, new Agent.ToolOptions(20L, Agent.ToolTimeoutBehavior.ERROR_AS_RESULT, null, null, null,
                false, List.of(), List.of(), null), null);

        JsonNode output = FunctionToolInvoker.invoke(FunctionToolInvocation.of(tool, context(), null));

        assertTrue(output.isTextual(), output.toString());
        assertTrue(output.textValue().contains("timed out after 20ms"), output.toString());
    }

    @Test
    void raiseOnTimeoutSurfacesTheTimeout() {
        var tool = tool("slow", (ctx, args) -> {
            Thread.sleep(5_000L);
            return JSON.createObjectNode();
        }, new Agent.ToolOptions(20L, Agent.ToolTimeoutBehavior.RAISE_EXCEPTION, null, null, null,
                false, List.of(), List.of(), null), emptySchema());

        assertThrows(ToolTimeoutException.class,
                () -> FunctionToolInvoker.invoke(FunctionToolInvocation.of(tool, context(), null)));
    }

    @Test
    void timeoutRecoverySuppliesTheResult() throws Exception {
        var recovered = new AtomicBoolean();
        var tool = tool("slow", (ctx, args) -> {
            Thread.sleep(5_000L);
            return JSON.createObjectNode();
        }, new Agent.ToolOptions(20L, Agent.ToolTimeoutBehavior.ERROR_AS_RESULT,
                (ctx, error) -> {
                    recovered.set(true);
                    return JSON.createObjectNode().put("fallback", error.timeoutMs());
                }, null, null, false, List.of(), List.of(), null), emptySchema());

        JsonNode output = FunctionToolInvoker.invoke(FunctionToolInvocation.of(tool, context(), null));

        assertTrue(recovered.get());
        assertEquals(20L, output.get("fallback").longValue());
    }

    @Test
    void behaviourDefaultsFollowTheOutputSchema() {
        assertSameBehaviour(Agent.ToolOptions.DEFAULT, null,
                Agent.ToolTimeoutBehavior.ERROR_AS_RESULT);
        assertSameBehaviour(Agent.ToolOptions.DEFAULT, emptySchema(),
                Agent.ToolTimeoutBehavior.RAISE_EXCEPTION);
    }

    @Test
    void outputValidationAcceptsMatchingAndRejectsMismatchedShapes() throws Exception {
        var tool = tool("shape", (ctx, args) -> JSON.createObjectNode().put("n", 1),
                Agent.ToolOptions.DEFAULT, JSON.createObjectNode()
                        .put("type", "object")
                        .<com.fasterxml.jackson.databind.node.ObjectNode>set("required",
                                JSON.createArrayNode().add("n")));

        var good = JSON.createObjectNode().put("n", 1);
        assertEquals(good, FunctionToolInvoker.validateOutput(tool, good, context()));

        assertThrows(RunException.class, () -> FunctionToolInvoker.validateOutput(tool,
                JSON.createObjectNode().put("other", 1), context()));
    }

    @Test
    void unstructuredToolsSkipValidation() {
        var tool = tool("loose", (ctx, args) -> JSON.createObjectNode(), Agent.ToolOptions.DEFAULT,
                null);
        var value = JSON.createObjectNode().put("anything", true);

        assertEquals(value, FunctionToolInvoker.validateOutput(tool, value, context()));
    }

    @Test
    void aCancelledRunIsRejectedBeforeTheHandlerRuns() {
        var calls = new AtomicInteger();
        var cancellation = new Cancellation();
        cancellation.cancel();
        var tool = tool("guarded", (ctx, args) -> {
            calls.incrementAndGet();
            return JSON.createObjectNode();
        }, Agent.ToolOptions.DEFAULT, null);

        assertThrows(Exception.class, () -> FunctionToolInvoker.invoke(
                FunctionToolInvocation.of(tool, new Agent.Context("run", "agent", "call", cancellation),
                        null)));
        assertEquals(0, calls.get());
    }

    @Test
    void invocationRejectsMissingInputs() {
        var tool = tool("noop", (ctx, args) -> JSON.createObjectNode(), Agent.ToolOptions.DEFAULT,
                null);

        assertThrows(NullPointerException.class,
                () -> new FunctionToolInvocation(null, context(), null, null));
        assertThrows(NullPointerException.class,
                () -> new FunctionToolInvocation(tool, null, null, null));
    }

    @Test
    void resultVariantsCarryTheirDiscriminator() {
        assertEquals("function_output", FunctionToolResult.FunctionOutput.TYPE);
        assertEquals("function_approval", FunctionToolResult.FunctionApproval.TYPE);
        assertEquals("hosted_mcp_tool_approval", FunctionToolResult.HostedMcpToolApproval.TYPE);
    }

    private static void assertSameBehaviour(Agent.ToolOptions options, JsonNode schema,
                                            Agent.ToolTimeoutBehavior expected) {
        assertEquals(expected, FunctionToolInvoker.timeoutBehavior(
                tool("probe", (ctx, args) -> JSON.createObjectNode(), options, schema)));
    }
}
