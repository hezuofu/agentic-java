package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Agent;
import io.agenticbox.error.InvalidToolOutputException;
import io.agenticbox.error.ToolOutputErrorContext;
import io.agenticbox.mcp.MCPToolCustomDataContext;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Ports {@code outputGuardrailBlockedMessage.ts}, {@code mcpUtil.ts} types and {@code errors.ts} additions. */
class GuardrailMessageAndMcpContextTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void stringConfigurationIsUsedAsIs() {
        Agent agent = Agent.builder("a").build();
        Supplier<String> resolver = OutputGuardrailBlockedMessages.createResolver(
                "custom block", agent, null).apply("my_guardrail");
        assertEquals("custom block", resolver.get());
    }

    @Test
    void emptyStringFallsBackToTheDefaultMessage() {
        Agent agent = Agent.builder("a").build();
        assertEquals(
                OutputGuardrailBlockedMessages.OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT,
                OutputGuardrailBlockedMessages.createResolver("", agent, null).apply("g").get());
    }

    @Test
    void formatterReceivesTheGuardrailNameAndMayReplaceTheMessage() {
        Agent agent = Agent.builder("a").build();
        Supplier<String> resolver = OutputGuardrailBlockedMessages.createResolver(
                (OutputGuardrailBlockedMessages.OutputGuardrailBlockedMessageFormatter) args -> {
                    assertEquals("g1", args.guardrailName());
                    assertEquals(agent, args.agent());
                    assertEquals(OutputGuardrailBlockedMessages.OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT,
                            args.defaultMessage());
                    return "blocked by " + args.guardrailName();
                },
                agent,
                null).apply("g1");
        assertEquals("blocked by g1", resolver.get());
    }

    @Test
    void formatterFailuresAndEmptyResultsFailClosed() {
        Agent agent = Agent.builder("a").build();
        Supplier<String> throwing = OutputGuardrailBlockedMessages.createResolver(
                (OutputGuardrailBlockedMessages.OutputGuardrailBlockedMessageFormatter) args -> {
                    throw new IllegalStateException("secret internals");
                },
                agent, null).apply("g");
        assertEquals(OutputGuardrailBlockedMessages.OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT, throwing.get());

        Supplier<String> blank = OutputGuardrailBlockedMessages.createResolver(
                (OutputGuardrailBlockedMessages.OutputGuardrailBlockedMessageFormatter) args -> "",
                agent, null).apply("g");
        assertEquals(OutputGuardrailBlockedMessages.OUTPUT_GUARDRAIL_BLOCKED_TOOL_OUTPUT, blank.get());
    }

    @Test
    void noConfigurationMeansNoResolver() {
        assertNull(OutputGuardrailBlockedMessages.createResolver(null, null, null));
    }

    @Test
    void invalidConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () ->
                OutputGuardrailBlockedMessages.createResolver(42, null, null));
    }

    @Test
    void mcpCustomDataContextDetachesItsMaps() {
        Agent agent = Agent.builder("a").build();
        Agent.Context context = new Agent.Context("run-1", "a", "call-1", null);
        MCPToolCustomDataContext custom = new MCPToolCustomDataContext(
                context, "server", "raw_tool", "mcp__server__raw_tool",
                Map.of("q", "x"), null, Map.of("k", "v"), Boolean.FALSE,
                MAPPER.createObjectNode().put("ok", true));
        assertEquals("server", custom.serverName());
        assertEquals("raw_tool", custom.toolName());
        assertEquals("mcp__server__raw_tool", custom.toolDisplayName());
        assertEquals("x", custom.arguments().get("q"));
        assertNull(custom.resultMeta());
        assertEquals("v", custom.structuredContent().get("k"));
        assertEquals(Boolean.FALSE, custom.isError());
        assertNotNull(custom.toolOutput());
        assertThrows(IllegalArgumentException.class, () -> new MCPToolCustomDataContext(
                null, "server", "t", "d", null, null, null, null, null));
    }

    @Test
    void invalidToolOutputErrorKeepsItsContext() {
        ToolOutputErrorContext context = ToolOutputErrorContext.of(MAPPER.createObjectNode().put("bad", 1));
        RuntimeException original = new RuntimeException("schema failed");
        InvalidToolOutputException error = new InvalidToolOutputException(
                "Invalid output", original, context, original);
        assertEquals("Invalid output", error.getMessage());
        assertEquals(original, error.originalError());
        assertEquals(context, error.toolOutput());
        assertEquals(original, error.getCause());
    }
}
