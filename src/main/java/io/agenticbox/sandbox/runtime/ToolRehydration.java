package io.agenticbox.sandbox.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import io.agenticbox.runner.ProcessedResponse;
import io.agenticbox.sandbox.SandboxAgent;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import io.agenticbox.tools.hosted.ApplyPatchTool;
import io.agenticbox.tools.hosted.Computer;
import io.agenticbox.tools.hosted.ComputerAction;
import io.agenticbox.tools.hosted.ComputerProvider;
import io.agenticbox.tools.hosted.ComputerTool;
import io.agenticbox.tools.hosted.Editor;
import io.agenticbox.tools.hosted.EditorInvocationContext;
import io.agenticbox.tools.hosted.Shell;
import io.agenticbox.tools.hosted.ShellAction;
import io.agenticbox.tools.hosted.ShellTool;
import io.agenticbox.tools.hosted.ShellToolEnvironment;
import io.agenticbox.tools.hosted.ToolOutputCustomDataExtractor;
import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Restores serialized execution-time tool metadata into non-executable
 * placeholder tools, mirroring {@code src/sandbox/runtime/toolRehydration.ts}.
 *
 * <p>When a {@code RunState} is serialized, execution-time tools (function,
 * computer, shell, apply-patch) are reduced to their wire metadata. On resume the
 * runner rebuilds a placeholder that preserves the shape the model sees but
 * fails loudly if it is actually invoked; the caller is expected to resume
 * through a runner configured with the real execution-time tools.
 *
 * <p>TypeScript marks placeholders with a non-enumerable symbol. The JVM port
 * keeps an identity-based registry instead, so the hosted tool records stay
 * untouched: {@link #isSerializedExecutionToolPlaceholder(Object)} is the
 * equivalent of {@code isSerializedExecutionToolPlaceholder(tool)}.
 */
public final class ToolRehydration {
    private ToolRehydration() {}

    private static final Set<Object> PLACEHOLDERS =
            Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    /** Mirrors {@code getSerializedFunctionToolPlaceholder} arguments. */
    public record FunctionPlaceholderArgs(
            Object agent,
            List<Agent.Tool> baseAgentTools,
            JsonNode serializedTool,
            ModelItem.FunctionCallItem toolCall,
            String toolIdentity,
            boolean allowSerializedExecutionToolPlaceholder) {
        public FunctionPlaceholderArgs {
            baseAgentTools = baseAgentTools == null ? List.of() : List.copyOf(baseAgentTools);
            Objects.requireNonNull(toolCall, "toolCall");
        }
    }

    /** Mirrors the shared {@code args} of the computer/shell/apply-patch placeholders. */
    public record HostedPlaceholderArgs(
            Object agent,
            List<Object> baseAgentTools,
            JsonNode serializedTool,
            String toolName,
            boolean allowSerializedExecutionToolPlaceholder) {
        public HostedPlaceholderArgs {
            baseAgentTools = baseAgentTools == null ? List.of() : List.copyOf(baseAgentTools);
        }
    }

    /** Equivalent of the TypeScript hidden-symbol check. */
    public static boolean isSerializedExecutionToolPlaceholder(Object tool) {
        return tool != null && PLACEHOLDERS.contains(tool);
    }

    /**
     * Mirrors {@code processedResponseRequiresExecutionToolRehydration}. Returns
     * {@code false} for a {@code null} response.
     */
    public static boolean processedResponseRequiresExecutionToolRehydration(ProcessedResponse processedResponse) {
        if (processedResponse == null) {
            return false;
        }
        for (ProcessedResponse.FunctionRun item : processedResponse.functions()) {
            if (isSerializedExecutionToolPlaceholder(item.tool())) {
                return true;
            }
        }
        for (ProcessedResponse.ComputerRun item : processedResponse.computerActions()) {
            if (isSerializedExecutionToolPlaceholder(item.computer())) {
                return true;
            }
        }
        for (ProcessedResponse.ShellRun item : processedResponse.shellActions()) {
            if (isSerializedExecutionToolPlaceholder(item.shell())) {
                return true;
            }
        }
        for (ProcessedResponse.ApplyPatchRun item : processedResponse.applyPatchActions()) {
            if (isSerializedExecutionToolPlaceholder(item.applyPatch())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Mirrors {@code getSerializedFunctionToolPlaceholder}.
     *
     * <p>TypeScript returns a {@code FunctionTool}; the JVM equivalent of a
     * function tool is {@link Agent.Tool}, so the placeholder is that record with
     * a handler that always throws. Tool namespaces are not carried on
     * {@link Model.ToolSpec} in this port, so the namespace re-assignment step
     * has no counterpart and the call namespace is only used for lookup.
     */
    public static Agent.Tool getSerializedFunctionToolPlaceholder(FunctionPlaceholderArgs args) {
        Objects.requireNonNull(args, "args");
        if (!canUseSerializedExecutionToolPlaceholder(
                args.agent(),
                args.allowSerializedExecutionToolPlaceholder(),
                hasConfiguredFunctionTool(args.baseAgentTools(), args.toolCall()),
                args.serializedTool(),
                "function")) {
            return null;
        }

        JsonNode serialized = args.serializedTool();
        String name = getSerializedToolName(serialized, args.toolCall().name());
        String description = textOr(serialized, "description", "Serialized execution-time tool " + name + ".");
        JsonNode parameters = objectOr(serialized, "parameters", defaultFunctionParameters());
        boolean strict = boolOr(serialized, "strict", true);
        boolean deferLoading = boolOr(serialized, "deferLoading", false);

        String identity = args.toolIdentity() == null ? name : args.toolIdentity();
        Model.ToolSpec spec = new Model.ToolSpec(name, description, parameters, strict, deferLoading,
                null, List.of(), null);
        Agent.Handler handler = (context, arguments) -> {
            throw createSerializedExecutionToolError("Function", identity);
        };
        Agent.Tool placeholder = new Agent.Tool(spec, handler, (context, arguments) -> false,
                null, null, null, null);
        return markPlaceholder(placeholder);
    }

    /** Mirrors {@code getSerializedComputerToolPlaceholder}. */
    public static ComputerTool getSerializedComputerToolPlaceholder(HostedPlaceholderArgs args) {
        Objects.requireNonNull(args, "args");
        if (!canUseSerializedExecutionToolPlaceholder(
                args.agent(),
                args.allowSerializedExecutionToolPlaceholder(),
                hasConfiguredTool(args.baseAgentTools(), "computer", args.toolName()),
                args.serializedTool(),
                "computer")) {
            return null;
        }

        String name = getSerializedToolName(args.serializedTool(), args.toolName());
        Computer placeholderComputer = new FailingComputer(createSerializedExecutionToolError("Computer", name));
        ComputerTool placeholder = new ComputerTool(name, ComputerProvider.of(placeholderComputer),
                (runContext, action, callId) -> false, null, null);
        return markPlaceholder(placeholder);
    }

    /** Mirrors {@code getSerializedShellToolPlaceholder}. */
    public static ShellTool getSerializedShellToolPlaceholder(HostedPlaceholderArgs args) {
        Objects.requireNonNull(args, "args");
        if (!canUseSerializedExecutionToolPlaceholder(
                args.agent(),
                args.allowSerializedExecutionToolPlaceholder(),
                hasConfiguredTool(args.baseAgentTools(), "shell", args.toolName()),
                args.serializedTool(),
                "shell")) {
            return null;
        }

        String name = getSerializedToolName(args.serializedTool(), args.toolName());
        UserError error = createSerializedExecutionToolError("Shell", name);
        Shell placeholderShell = action -> {
            throw error;
        };
        ShellTool placeholder = new ShellTool(name, new ShellToolEnvironment.Local(), placeholderShell,
                (runContext, action, callId) -> false, null, null);
        return markPlaceholder(placeholder);
    }

    /** Mirrors {@code getSerializedApplyPatchToolPlaceholder}. */
    public static ApplyPatchTool getSerializedApplyPatchToolPlaceholder(HostedPlaceholderArgs args) {
        Objects.requireNonNull(args, "args");
        if (!canUseSerializedExecutionToolPlaceholder(
                args.agent(),
                args.allowSerializedExecutionToolPlaceholder(),
                hasConfiguredTool(args.baseAgentTools(), "apply_patch", args.toolName()),
                args.serializedTool(),
                "apply_patch")) {
            return null;
        }

        String name = getSerializedToolName(args.serializedTool(), args.toolName());
        UserError error = createSerializedExecutionToolError("Apply patch", name);
        Editor placeholderEditor = new Editor() {
            @Override
            public io.agenticbox.tools.hosted.ApplyPatchResult createFile(
                    ApplyPatchOperation.CreateFile operation, EditorInvocationContext context) {
                throw error;
            }

            @Override
            public io.agenticbox.tools.hosted.ApplyPatchResult updateFile(
                    ApplyPatchOperation.UpdateFile operation, EditorInvocationContext context) {
                throw error;
            }

            @Override
            public io.agenticbox.tools.hosted.ApplyPatchResult deleteFile(
                    ApplyPatchOperation.DeleteFile operation, EditorInvocationContext context) {
                throw error;
            }
        };
        ApplyPatchTool placeholder = new ApplyPatchTool(name, placeholderEditor,
                (runContext, operation, callId) -> false, null, null, null);
        return markPlaceholder(placeholder);
    }

    // --- helpers -----------------------------------------------------------------

    private static <T> T markPlaceholder(T tool) {
        PLACEHOLDERS.add(tool);
        return tool;
    }

    private static boolean canUseSerializedExecutionToolPlaceholder(Object agent,
                                                                   boolean allowSerializedExecutionToolPlaceholder,
                                                                   boolean configuredToolExists,
                                                                   JsonNode serializedTool,
                                                                   String type) {
        return allowSerializedExecutionToolPlaceholder
                && isSandboxAgent(agent)
                && !configuredToolExists
                && serializedTool != null
                && serializedTool.isObject()
                && type.equals(serializedTool.path("type").asText(null));
    }

    /**
     * The TypeScript runtime types the agent as {@code Agent} and tests
     * {@code isSandboxAgent(agent)}. This port has no agent tag, so the sandbox
     * identity is structural: only {@link SandboxAgent} instances qualify.
     */
    private static boolean isSandboxAgent(Object agent) {
        return agent instanceof SandboxAgent;
    }

    private static boolean hasConfiguredFunctionTool(List<Agent.Tool> tools, ModelItem.FunctionCallItem toolCall) {
        String callName = toolCall.name();
        if (callName == null || callName.isEmpty()) {
            return false;
        }
        for (Agent.Tool tool : tools) {
            if (tool != null && tool.spec() != null && callName.equals(tool.spec().name())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasConfiguredTool(List<Object> tools, String type, String name) {
        if (name == null) {
            return false;
        }
        for (Object tool : tools) {
            String toolType = null;
            String toolName = null;
            if (tool instanceof ComputerTool computerTool) {
                toolType = "computer";
                toolName = computerTool.name();
            } else if (tool instanceof ShellTool shellTool) {
                toolType = "shell";
                toolName = shellTool.name();
            } else if (tool instanceof ApplyPatchTool applyPatchTool) {
                toolType = "apply_patch";
                toolName = applyPatchTool.name();
            } else if (tool instanceof io.agenticbox.tools.hosted.HostedTool hosted) {
                toolType = hosted.type();
                toolName = readHostedName(tool);
            }
            if (type.equals(toolType) && name.equals(toolName)) {
                return true;
            }
        }
        return false;
    }

    private static String readHostedName(Object tool) {
        try {
            return (String) tool.getClass().getMethod("name").invoke(tool);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    private static String getSerializedToolName(JsonNode serializedTool, String fallbackName) {
        if (serializedTool != null && serializedTool.isObject()) {
            JsonNode name = serializedTool.get("name");
            if (name != null && name.isTextual()) {
                return name.asText();
            }
        }
        return fallbackName;
    }

    private static UserError createSerializedExecutionToolError(String type, String name) {
        return new UserError(type + " tool " + name
                + " was restored from serialized execution-time metadata without an executable handler."
                + " Resume the RunState through Runner.run() with the matching execution-time tool"
                + " configuration before executing it.");
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        if (node != null && node.isObject()) {
            JsonNode value = node.get(field);
            if (value != null && value.isTextual()) {
                return value.asText();
            }
        }
        return fallback;
    }

    private static boolean boolOr(JsonNode node, String field, boolean fallback) {
        if (node != null && node.isObject()) {
            JsonNode value = node.get(field);
            if (value != null && value.isBoolean()) {
                return value.booleanValue();
            }
        }
        return fallback;
    }

    private static JsonNode objectOr(JsonNode node, String field, JsonNode fallback) {
        if (node != null && node.isObject()) {
            JsonNode value = node.get(field);
            if (value != null && value.isObject()) {
                return value;
            }
        }
        return fallback;
    }

    private static JsonNode defaultFunctionParameters() {
        ObjectNode schema = JsonNodeFactory.instance.objectNode();
        schema.put("type", "object");
        schema.set("properties", JsonNodeFactory.instance.objectNode());
        schema.set("required", JsonNodeFactory.instance.arrayNode());
        schema.put("additionalProperties", false);
        return schema;
    }

    /** A {@link Computer} whose every operation fails with the rehydration error. */
    private static final class FailingComputer implements Computer {
        private final UserError error;

        FailingComputer(UserError error) {
            this.error = error;
        }

        @Override
        public String screenshot(io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }

        @Override
        public void click(int x, int y, Computer.Button button, io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }

        @Override
        public void doubleClick(int x, int y, io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }

        @Override
        public void scroll(int x, int y, int scrollX, int scrollY,
                          io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }

        @Override
        public void type(String text, io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }

        @Override
        public void wait(io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }

        @Override
        public void move(int x, int y, io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }

        @Override
        public void keypress(List<String> keys, io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }

        @Override
        public void drag(List<ComputerAction.Point> path, io.agenticbox.tools.hosted.RunContext runContext) {
            throw error;
        }
    }


}


