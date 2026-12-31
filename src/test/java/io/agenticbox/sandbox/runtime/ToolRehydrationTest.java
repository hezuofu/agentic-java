package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Agent;
import io.agenticbox.error.UserError;
import io.agenticbox.runner.ProcessedResponse;
import io.agenticbox.sandbox.SandboxAgent;
import io.agenticbox.sandbox.SandboxAgentOptions;
import io.agenticbox.tools.hosted.ApplyPatchTool;
import io.agenticbox.tools.hosted.ComputerTool;
import io.agenticbox.tools.hosted.ShellTool;
import io.agenticbox.types.ModelItem;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToolRehydrationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Agent agent() {
        return Agent.builder("researcher").build();
    }

    private static SandboxAgent sandboxAgent() {
        return new SandboxAgent(SandboxAgentOptions.defaults(agent()));
    }

    private static ModelItem.FunctionCallItem call(String name) {
        return new ModelItem.FunctionCallItem(null, "call_1", name, null, "completed", "{}", null, null);
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Test
    void functionPlaceholderUsesSerializedMetadataAndFailsOnInvoke() {
        JsonNode serialized = json("""
                {"type":"function","name":"lookup","description":"Look things up",
                 "parameters":{"type":"object","properties":{"q":{"type":"string"}},"required":["q"]},"strict":false}
                """);
        Agent.Tool placeholder = ToolRehydration.getSerializedFunctionToolPlaceholder(
                new ToolRehydration.FunctionPlaceholderArgs(sandboxAgent(), List.of(), serialized,
                        call("lookup"), "lookup", true));

        assertNotNull(placeholder);
        assertTrue(ToolRehydration.isSerializedExecutionToolPlaceholder(placeholder));
        assertTrue(placeholder.spec().name().equals("lookup"));
        assertTrue(placeholder.spec().description().equals("Look things up"));
        assertFalse(placeholder.spec().strict());
        assertTrue(placeholder.spec().inputSchema().path("required").isArray());

        UserError error = assertThrows(UserError.class, () -> placeholder.handler().run(null, json("{}")));
        assertTrue(error.getMessage().contains("Function tool lookup was restored from serialized execution-time metadata"));
        assertTrue(error.getMessage().contains("Runner.run()"));
    }

    @Test
    void functionPlaceholderDefaultsDescriptionParametersAndStrict() {
        Agent.Tool placeholder = ToolRehydration.getSerializedFunctionToolPlaceholder(
                new ToolRehydration.FunctionPlaceholderArgs(sandboxAgent(), List.of(),
                        json("{\"type\":\"function\"}"), call("lookup"), "lookup", true));

        assertNotNull(placeholder);
        assertTrue(placeholder.spec().description().equals("Serialized execution-time tool lookup."));
        assertTrue(placeholder.spec().strict());
        assertFalse(placeholder.spec().deferLoading());
        JsonNode schema = placeholder.spec().inputSchema();
        assertTrue(schema.path("type").asText().equals("object"));
        assertTrue(schema.path("required").isArray());
        assertFalse(schema.path("additionalProperties").asBoolean(true));
    }

    @Test
    void placeholderIsSkippedWhenTheToolIsAlreadyConfigured() {
        Agent.Tool configured = new Agent.Tool(
                new io.agenticbox.Model.ToolSpec("lookup", "Live tool",
                        json("{\"type\":\"object\",\"properties\":{}}")),
                (context, arguments) -> json("{}"));

        Agent.Tool placeholder = ToolRehydration.getSerializedFunctionToolPlaceholder(
                new ToolRehydration.FunctionPlaceholderArgs(sandboxAgent(), List.of(configured),
                        json("{\"type\":\"function\",\"name\":\"lookup\"}"), call("lookup"), "lookup", true));
        assertNull(placeholder);
    }

    @Test
    void placeholderRequiresSandboxAgentAndPermission() {
        JsonNode serialized = json("{\"type\":\"function\",\"name\":\"lookup\"}");
        assertNull(ToolRehydration.getSerializedFunctionToolPlaceholder(
                new ToolRehydration.FunctionPlaceholderArgs(agent(), List.of(), serialized,
                        call("lookup"), "lookup", true)));
        assertNull(ToolRehydration.getSerializedFunctionToolPlaceholder(
                new ToolRehydration.FunctionPlaceholderArgs(sandboxAgent(), List.of(), serialized,
                        call("lookup"), "lookup", false)));
    }

    @Test
    void placeholderIgnoresMismatchedSerializedType() {
        assertNull(ToolRehydration.getSerializedFunctionToolPlaceholder(
                new ToolRehydration.FunctionPlaceholderArgs(sandboxAgent(), List.of(),
                        json("{\"type\":\"computer\",\"name\":\"lookup\"}"), call("lookup"), "lookup", true)));
    }

    @Test
    void computerPlaceholderExposesNameAndFailsOnUse() {
        ComputerTool placeholder = ToolRehydration.getSerializedComputerToolPlaceholder(
                new ToolRehydration.HostedPlaceholderArgs(sandboxAgent(), List.of(),
                        json("{\"type\":\"computer\",\"name\":\"browser\"}"), "computer_use_preview", true));

        assertNotNull(placeholder);
        assertTrue(ToolRehydration.isSerializedExecutionToolPlaceholder(placeholder));
        assertTrue(placeholder.name().equals("browser"));
        UserError error = assertThrows(UserError.class, () -> placeholder.computer().provide(null).screenshot(null));
        assertTrue(error.getMessage().startsWith("Computer tool browser was restored"));
    }

    @Test
    void shellPlaceholderUsesLocalEnvironmentAndFailsOnRun() {
        ShellTool placeholder = ToolRehydration.getSerializedShellToolPlaceholder(
                new ToolRehydration.HostedPlaceholderArgs(sandboxAgent(), List.of(),
                        json("{\"type\":\"shell\",\"name\":\"bash\"}"), "shell", true));

        assertNotNull(placeholder);
        assertTrue(placeholder.name().equals("bash"));
        assertTrue(placeholder.environment().type().equals("local"));
        UserError error = assertThrows(UserError.class, () -> placeholder.shell().run(null));
        assertTrue(error.getMessage().startsWith("Shell tool bash was restored"));
    }

    @Test
    void applyPatchPlaceholderFailsOnEditorOperations() {
        ApplyPatchTool placeholder = ToolRehydration.getSerializedApplyPatchToolPlaceholder(
                new ToolRehydration.HostedPlaceholderArgs(sandboxAgent(), List.of(),
                        json("{\"type\":\"apply_patch\",\"name\":\"patch\"}"), "apply_patch", true));

        assertNotNull(placeholder);
        assertTrue(placeholder.name().equals("patch"));
        UserError error = assertThrows(UserError.class, () -> placeholder.editor()
                .deleteFile(new io.agenticbox.tools.hosted.ApplyPatchOperation.DeleteFile("/workspace/a.txt"), null));
        assertTrue(error.getMessage().startsWith("Apply patch tool patch was restored"));
    }

    @Test
    void hostedPlaceholderRequiresSandboxAgent() {
        assertNull(ToolRehydration.getSerializedShellToolPlaceholder(
                new ToolRehydration.HostedPlaceholderArgs(agent(), List.of(),
                        json("{\"type\":\"shell\",\"name\":\"bash\"}"), "shell", true)));
    }

    @Test
    void processedResponseDetectsPlaceholdersAcrossActionLists() {
        ProcessedResponse empty = new ProcessedResponse(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        assertFalse(ToolRehydration.processedResponseRequiresExecutionToolRehydration(null));
        assertFalse(ToolRehydration.processedResponseRequiresExecutionToolRehydration(empty));
        assertFalse(empty.hasToolsOrApprovalsToRun());

        ShellTool placeholder = ToolRehydration.getSerializedShellToolPlaceholder(
                new ToolRehydration.HostedPlaceholderArgs(sandboxAgent(), List.of(),
                        json("{\"type\":\"shell\",\"name\":\"bash\"}"), "shell", true));
        io.agenticbox.tools.hosted.ShellAction action = new io.agenticbox.tools.hosted.ShellAction(List.of("echo hi"), null, null);
        ProcessedResponse response = new ProcessedResponse(List.of(), List.of(), List.of(),
                List.of(new ProcessedResponse.ShellRun(action, placeholder)), List.of(), List.of());

        assertTrue(response.hasToolsOrApprovalsToRun());
        assertTrue(ToolRehydration.processedResponseRequiresExecutionToolRehydration(response));
    }

    @Test
    void processedResponseWithoutPlaceholdersDoesNotRequestRehydration() {
        Agent.Tool configured = new Agent.Tool(
                new io.agenticbox.Model.ToolSpec("lookup", "Live tool",
                        json("{\"type\":\"object\",\"properties\":{}}")),
                (context, arguments) -> json("{}"));
        ProcessedResponse response = new ProcessedResponse(List.of(),
                List.of(new ProcessedResponse.FunctionRun(call("lookup"), configured)),
                List.of(), List.of(), List.of(), List.of("lookup"));

        assertTrue(response.hasToolsOrApprovalsToRun());
        assertFalse(ToolRehydration.processedResponseRequiresExecutionToolRehydration(response));
    }
}

