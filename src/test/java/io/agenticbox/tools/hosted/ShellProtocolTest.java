package io.agenticbox.tools.hosted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.List;
import org.junit.jupiter.api.Test;

class ShellProtocolTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void shellActionRoundTrips() {
        ShellAction action = new ShellAction(List.of("echo hi", "ls"), 1_000, 5_000);
        assertEquals(action, ShellAction.fromJson(action.toJson()));
        assertEquals(List.of("echo hi", "ls"), ShellAction.fromJson(action.toJson()).commands());
        assertEquals(1_000, ShellAction.fromJson(action.toJson()).timeoutMs());
        assertEquals(5_000, ShellAction.fromJson(action.toJson()).maxOutputLength());
    }

    @Test
    void shellActionValidatesLimits() {
        assertThrows(IllegalArgumentException.class, () -> new ShellAction(List.of("x"), -1, null));
        assertThrows(IllegalArgumentException.class, () -> new ShellAction(List.of("x"), null, -1));
    }

    @Test
    void outcomeRoundTrips() {
        ShellCallOutcome[] outcomes = {
                new ShellCallOutcome.Timeout(),
                new ShellCallOutcome.Exit(0),
                new ShellCallOutcome.Exit(null),
        };
        for (ShellCallOutcome outcome : outcomes) {
            assertEquals(outcome, ShellCallOutcome.fromJson(outcome.toJson()));
        }
    }

    @Test
    void outputResultRoundTrips() {
        ShellOutputResult result = new ShellOutputResult("out", "err", new ShellCallOutcome.Exit(1));
        assertEquals(result, ShellOutputResult.fromJson(result.toJson()));
    }

    @Test
    void shellResultRoundTrips() {
        ShellResult result = new ShellResult(
                List.of(new ShellOutputResult("a", "b", new ShellCallOutcome.Exit(0))),
                100,
                JsonNodeFactory.instance.objectNode().put("k", "v"));
        assertEquals(result.output(), ShellResult.fromJson(result.toJson()).output());
        assertEquals(100, ShellResult.fromJson(result.toJson()).maxOutputLength());
        assertEquals("v", ShellResult.fromJson(result.toJson()).providerData().path("k").asText());
    }

    @Test
    void computerToolOutputRoundTrips() {
        ComputerToolOutput output = new ComputerToolOutput("data:image/png;base64,AAAA");
        assertEquals(output, ComputerToolOutput.fromJson(output.toJson()));
        assertEquals("computer_screenshot", output.type());
    }
}
