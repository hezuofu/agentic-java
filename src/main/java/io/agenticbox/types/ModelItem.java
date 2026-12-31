package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The protocol item union. Mirrors the TypeScript {@code ModelItem} union from
 * {@code types/protocol.ts} - every message, tool call/result, hosted tool call, reasoning,
 * compaction and unknown item.
 *
 * <p>All concrete items are nested records. Message items additionally implement
 * {@link MessageItem}, tool {@code call} items implement {@link ToolCallItem}, and items that a
 * model may emit (the {@code OutputModelItem} union) implement {@link OutputModelItem}.
 */
public sealed interface ModelItem extends ItemBase {

    String STATUS_IN_PROGRESS = "in_progress";
    String STATUS_COMPLETED = "completed";
    String STATUS_INCOMPLETE = "incomplete";
    String STATUS_FAILED = "failed";

    Set<String> CALL_STATUSES = Set.of(STATUS_IN_PROGRESS, STATUS_COMPLETED, STATUS_INCOMPLETE);
    Set<String> PATCH_CALL_STATUSES = Set.of(STATUS_IN_PROGRESS, STATUS_COMPLETED);
    Set<String> PATCH_RESULT_STATUSES = Set.of(STATUS_COMPLETED, STATUS_FAILED);
    Set<String> PROGRAM_RESULT_STATUSES = Set.of(STATUS_COMPLETED, STATUS_INCOMPLETE);
    Set<String> MESSAGE_PHASES = Set.of("commentary", "final_answer");
    Set<String> TOOL_SEARCH_EXECUTION = Set.of("client", "server");
    Set<String> CLICK_BUTTONS = Set.of("left", "right", "wheel", "back", "forward");

    /** The discriminated-union type discriminator ({@code message} for message items). */
    String type();

    /** Serializes this item to its JSON representation. */
    ObjectNode toJson();

    // ------------------------------------------------------------------
    // Support: tool caller
    // ------------------------------------------------------------------

    /** Identifies who invoked a tool call. */
    sealed interface ToolCaller {
        String type();

        ObjectNode toJson();

        record Direct() implements ToolCaller {
            public static final Direct INSTANCE = new Direct();
            @Override public String type() { return "direct"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                return node;
            }
        }

        record Program(String callerId) implements ToolCaller {
            public Program {
                callerId = Objects.requireNonNull(callerId, "callerId");
            }
            @Override public String type() { return "program"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("callerId", callerId);
                return node;
            }
        }

        static ToolCaller fromJson(JsonNode node) {
            if (node == null || node.isNull()) {
                return null;
            }
            String type = TypesJson.requireText(node, "type");
            if ("direct".equals(type)) {
                return Direct.INSTANCE;
            }
            if ("program".equals(type)) {
                return new Program(TypesJson.requireText(node, "callerId"));
            }
            throw new IllegalArgumentException("Unknown caller type: " + type);
        }
    }

    // ------------------------------------------------------------------
    // Support: computer actions
    // ------------------------------------------------------------------

    /** A single computer-use action. Mirrors the TypeScript {@code computerActions} union. */
    sealed interface ComputerAction {
        String type();

        ObjectNode toJson();

        record Screenshot() implements ComputerAction {
            public static final Screenshot INSTANCE = new Screenshot();
            @Override public String type() { return "screenshot"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                return node;
            }
        }

        record Click(double x, double y, String button) implements ComputerAction {
            public Click {
                button = TypesJson.checkEnum(button, "button", CLICK_BUTTONS);
            }
            @Override public String type() { return "click"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("x", x);
                node.put("y", y);
                node.put("button", button);
                return node;
            }
        }

        record DoubleClick(double x, double y) implements ComputerAction {
            @Override public String type() { return "double_click"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("x", x);
                node.put("y", y);
                return node;
            }
        }

        record Scroll(double x, double y, double scrollX, double scrollY) implements ComputerAction {
            @Override public String type() { return "scroll"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("x", x);
                node.put("y", y);
                node.put("scroll_x", scrollX);
                node.put("scroll_y", scrollY);
                return node;
            }
        }

        record Type(String text) implements ComputerAction {
            public Type {
                text = Objects.requireNonNull(text, "text");
            }
            @Override public String type() { return "type"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("text", text);
                return node;
            }
        }

        record Wait() implements ComputerAction {
            public static final Wait INSTANCE = new Wait();
            @Override public String type() { return "wait"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                return node;
            }
        }

        record Move(double x, double y) implements ComputerAction {
            @Override public String type() { return "move"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("x", x);
                node.put("y", y);
                return node;
            }
        }

        record Keypress(List<String> keys) implements ComputerAction {
            public Keypress {
                keys = keys == null ? List.of() : List.copyOf(keys);
            }
            @Override public String type() { return "keypress"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                ArrayNode keysNode = node.putArray("keys");
                keys.forEach(keysNode::add);
                return node;
            }
        }

        /** A point in a drag path. */
        record Point(double x, double y) {
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("x", x);
                node.put("y", y);
                return node;
            }
        }

        record Drag(List<Point> path) implements ComputerAction {
            public Drag {
                path = path == null ? List.of() : List.copyOf(path);
            }
            @Override public String type() { return "drag"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                ArrayNode pathNode = node.putArray("path");
                path.forEach(point -> pathNode.add(point.toJson()));
                return node;
            }
        }

        static ComputerAction fromJson(JsonNode node) {
            String type = TypesJson.requireText(node, "type");
            switch (type) {
                case "screenshot": return Screenshot.INSTANCE;
                case "click": return new Click(node.path("x").asDouble(), node.path("y").asDouble(), TypesJson.requireText(node, "button"));
                case "double_click": return new DoubleClick(node.path("x").asDouble(), node.path("y").asDouble());
                case "scroll": return new Scroll(node.path("x").asDouble(), node.path("y").asDouble(),
                        node.path("scroll_x").asDouble(), node.path("scroll_y").asDouble());
                case "type": return new Type(TypesJson.requireText(node, "text"));
                case "wait": return Wait.INSTANCE;
                case "move": return new Move(node.path("x").asDouble(), node.path("y").asDouble());
                case "keypress": {
                    List<String> keys = new ArrayList<>();
                    JsonNode keysNode = node.get("keys");
                    if (keysNode != null && keysNode.isArray()) {
                        for (JsonNode key : keysNode) {
                            keys.add(key.asText());
                        }
                    }
                    return new Keypress(keys);
                }
                case "drag": {
                    List<Point> path = new ArrayList<>();
                    JsonNode pathNode = node.get("path");
                    if (pathNode != null && pathNode.isArray()) {
                        for (JsonNode point : pathNode) {
                            path.add(new Point(point.path("x").asDouble(), point.path("y").asDouble()));
                        }
                    }
                    return new Drag(path);
                }
                default:
                    throw new IllegalArgumentException("Unknown computer action type: " + type);
            }
        }
    }

    // ------------------------------------------------------------------
    // Support: shell
    // ------------------------------------------------------------------

    /** Commands to execute in a shell tool. */
    record ShellAction(List<String> commands, Integer timeoutMs, Integer maxOutputLength) {
        public ShellAction {
            commands = commands == null ? List.of() : List.copyOf(commands);
            if (timeoutMs != null && timeoutMs < 0) {
                throw new IllegalArgumentException("timeoutMs must be >= 0");
            }
            if (maxOutputLength != null && maxOutputLength < 0) {
                throw new IllegalArgumentException("maxOutputLength must be >= 0");
            }
        }

        public ShellAction(List<String> commands) {
            this(commands, null, null);
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            ArrayNode commandsNode = node.putArray("commands");
            commands.forEach(commandsNode::add);
            if (timeoutMs != null) {
                node.put("timeoutMs", timeoutMs);
            }
            if (maxOutputLength != null) {
                node.put("maxOutputLength", maxOutputLength);
            }
            return node;
        }

        public static ShellAction fromJson(JsonNode node) {
            List<String> commands = new ArrayList<>();
            JsonNode commandsNode = node.get("commands");
            if (commandsNode != null && commandsNode.isArray()) {
                for (JsonNode command : commandsNode) {
                    commands.add(command.asText());
                }
            }
            Integer timeoutMs = node.get("timeoutMs") == null || node.get("timeoutMs").isNull()
                    ? null : node.get("timeoutMs").asInt();
            Integer maxOutputLength = node.get("maxOutputLength") == null || node.get("maxOutputLength").isNull()
                    ? null : node.get("maxOutputLength").asInt();
            return new ShellAction(commands, timeoutMs, maxOutputLength);
        }
    }

    /** How a shell command finished. */
    sealed interface ShellCallOutcome {
        String type();

        ObjectNode toJson();

        record Timeout() implements ShellCallOutcome {
            public static final Timeout INSTANCE = new Timeout();
            @Override public String type() { return "timeout"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                return node;
            }
        }

        record Exit(Integer exitCode) implements ShellCallOutcome {
            @Override public String type() { return "exit"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("exitCode", exitCode == null ? null : exitCode.intValue());
                return node;
            }
        }

        static ShellCallOutcome fromJson(JsonNode node) {
            String type = TypesJson.requireText(node, "type");
            if ("timeout".equals(type)) {
                return Timeout.INSTANCE;
            }
            if ("exit".equals(type)) {
                JsonNode exitCode = node.get("exitCode");
                return new Exit(exitCode == null || exitCode.isNull() ? null : exitCode.asInt());
            }
            throw new IllegalArgumentException("Unknown shell call outcome type: " + type);
        }
    }

    /** Per-shell-command stdout/stderr output; extra fields are preserved in {@code providerData}. */
    record ShellCallOutputContent(String stdout, String stderr, ShellCallOutcome outcome, JsonNode providerData) {
        public ShellCallOutputContent {
            stdout = stdout == null ? "" : stdout;
            stderr = stderr == null ? "" : stderr;
            outcome = Objects.requireNonNull(outcome, "outcome");
            providerData = TypesJson.copy(providerData);
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("stdout", stdout);
            node.put("stderr", stderr);
            node.set("outcome", outcome.toJson());
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ShellCallOutputContent fromJson(JsonNode node) {
            return new ShellCallOutputContent(TypesJson.optText(node, "stdout"),
                    TypesJson.optText(node, "stderr"), ShellCallOutcome.fromJson(node.get("outcome")),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    // ------------------------------------------------------------------
    // Support: apply-patch operations
    // ------------------------------------------------------------------

    /** An apply-patch file operation. Mirrors the TypeScript {@code ApplyPatchOperation} union. */
    sealed interface ApplyPatchOperation {
        String type();

        ObjectNode toJson();

        record CreateFile(String path, String diff) implements ApplyPatchOperation {
            public CreateFile {
                path = Objects.requireNonNull(path, "path");
                diff = Objects.requireNonNull(diff, "diff");
            }
            @Override public String type() { return "create_file"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("path", path);
                node.put("diff", diff);
                return node;
            }
        }

        record UpdateFile(String path, String diff, String moveTo) implements ApplyPatchOperation {
            public UpdateFile {
                path = Objects.requireNonNull(path, "path");
                diff = Objects.requireNonNull(diff, "diff");
            }
            public UpdateFile(String path, String diff) {
                this(path, diff, null);
            }
            @Override public String type() { return "update_file"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("path", path);
                node.put("diff", diff);
                TypesJson.putText(node, "moveTo", moveTo);
                return node;
            }
        }

        record DeleteFile(String path) implements ApplyPatchOperation {
            public DeleteFile {
                path = Objects.requireNonNull(path, "path");
            }
            @Override public String type() { return "delete_file"; }
            public ObjectNode toJson() {
                ObjectNode node = TypesJson.object();
                node.put("type", type());
                node.put("path", path);
                return node;
            }
        }

        static ApplyPatchOperation fromJson(JsonNode node) {
            String type = TypesJson.requireText(node, "type");
            switch (type) {
                case "create_file": return new CreateFile(TypesJson.requireText(node, "path"), TypesJson.requireText(node, "diff"));
                case "update_file": return new UpdateFile(TypesJson.requireText(node, "path"), TypesJson.requireText(node, "diff"), TypesJson.optText(node, "moveTo"));
                case "delete_file": return new DeleteFile(TypesJson.requireText(node, "path"));
                default:
                    throw new IllegalArgumentException("Unknown apply-patch operation type: " + type);
            }
        }
    }

    // ------------------------------------------------------------------
    // Message items
    // ------------------------------------------------------------------

    /** A system message ({@code role: "system"}). */
    record SystemMessageItem(String id, String content, JsonNode providerData) implements ModelItem, MessageItem {
        public SystemMessageItem {
            content = Objects.requireNonNull(content, "content");
            providerData = TypesJson.copy(providerData);
        }

        public SystemMessageItem(String content) {
            this(null, content, null);
        }

        @Override public String type() { return "message"; }
        @Override public String role() { return "system"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("role", role());
            node.put("content", content);
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static SystemMessageItem fromJson(JsonNode node) {
            return new SystemMessageItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "content"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** An assistant message ({@code role: "assistant"}). */
    record AssistantMessageItem(String id, String phase, String status,
                                List<Content.AssistantContent> content, JsonNode providerData)
            implements ModelItem, MessageItem, OutputModelItem {
        public AssistantMessageItem {
            phase = TypesJson.checkEnum(phase, "phase", MESSAGE_PHASES);
            status = TypesJson.checkEnum(status, "status", CALL_STATUSES);
            content = content == null ? List.of() : List.copyOf(content);
            providerData = TypesJson.copy(providerData);
        }

        public AssistantMessageItem(String status, List<Content.AssistantContent> content) {
            this(null, null, status, content, null);
        }

        @Override public String type() { return "message"; }
        @Override public String role() { return "assistant"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("role", role());
            TypesJson.putText(node, "phase", phase);
            node.put("status", status);
            ArrayNode contentNode = node.putArray("content");
            content.forEach(item -> contentNode.add(item.toJson()));
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static AssistantMessageItem fromJson(JsonNode node) {
            return new AssistantMessageItem(TypesJson.optText(node, "id"),
                    TypesJson.optText(node, "phase"), TypesJson.requireText(node, "status"),
                    Content.assistantContentList(node), TypesJson.optNode(node, "providerData"));
        }
    }

    /** A user message ({@code role: "user"}). The content may be a string or a list of user content blocks. */
    record UserMessageItem(String id, JsonNode content, JsonNode providerData)
            implements ModelItem, MessageItem {
        public UserMessageItem {
            content = TypesJson.copy(content);
            providerData = TypesJson.copy(providerData);
        }

        public static UserMessageItem ofText(String text) {
            return new UserMessageItem(null, TypesJson.mapper().getNodeFactory().textNode(text), null);
        }

        public static UserMessageItem of(List<Content.UserContent> content) {
            ArrayNode array = TypesJson.array();
            content.forEach(item -> array.add(item.toJson()));
            return new UserMessageItem(null, array, null);
        }

        @Override public String type() { return "message"; }
        @Override public String role() { return "user"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("role", role());
            TypesJson.putNode(node, "content", content);
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static UserMessageItem fromJson(JsonNode node) {
            return new UserMessageItem(TypesJson.optText(node, "id"),
                    TypesJson.optNode(node, "content"), TypesJson.optNode(node, "providerData"));
        }
    }

    // ------------------------------------------------------------------
    // Tool call items
    // ------------------------------------------------------------------

    /** A programmatic tool call ({@code program}). */
    record ProgramCallItem(String id, String callId, String code, String fingerprint, JsonNode providerData)
            implements ModelItem, ToolCallItem, OutputModelItem {
        public ProgramCallItem {
            callId = Objects.requireNonNull(callId, "callId");
            code = Objects.requireNonNull(code, "code");
            fingerprint = Objects.requireNonNull(fingerprint, "fingerprint");
            providerData = TypesJson.copy(providerData);
        }

        public ProgramCallItem(String id, String callId, String code, String fingerprint) {
            this(id, callId, code, fingerprint, null);
        }

        @Override public String type() { return "program"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            node.put("code", code);
            node.put("fingerprint", fingerprint);
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ProgramCallItem fromJson(JsonNode node) {
            return new ProgramCallItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), TypesJson.requireText(node, "code"),
                    TypesJson.requireText(node, "fingerprint"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** The result of a programmatic tool call ({@code program_output}). */
    record ProgramCallResultItem(String id, String callId, String output, String status, JsonNode providerData)
            implements ModelItem, OutputModelItem {
        public ProgramCallResultItem {
            callId = Objects.requireNonNull(callId, "callId");
            output = output == null ? "" : output;
            status = TypesJson.checkEnum(status, "status", PROGRAM_RESULT_STATUSES);
            providerData = TypesJson.copy(providerData);
        }

        public ProgramCallResultItem(String id, String callId, String output, String status) {
            this(id, callId, output, status, null);
        }

        @Override public String type() { return "program_output"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            node.put("output", output);
            node.put("status", status);
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ProgramCallResultItem fromJson(JsonNode node) {
            return new ProgramCallResultItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), TypesJson.optText(node, "output"),
                    TypesJson.requireText(node, "status"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** A hosted tool call, e.g. {@code web_search_call} or {@code file_search_call}. */
    record HostedToolCallItem(String id, String name, String arguments, String status, String output,
                              ToolCaller caller, JsonNode providerData)
            implements ModelItem, ToolCallItem, OutputModelItem {
        public HostedToolCallItem {
            name = Objects.requireNonNull(name, "name");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "hosted_tool_call"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("name", name);
            TypesJson.putText(node, "arguments", arguments);
            TypesJson.putText(node, "status", status);
            TypesJson.putText(node, "output", output);
            if (caller != null) {
                node.set("caller", caller.toJson());
            }
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static HostedToolCallItem fromJson(JsonNode node) {
            return new HostedToolCallItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "name"), TypesJson.optText(node, "arguments"),
                    TypesJson.optText(node, "status"), TypesJson.optText(node, "output"),
                    ToolCaller.fromJson(node.get("caller")), TypesJson.optNode(node, "providerData"));
        }
    }

    /** A function tool call ({@code function_call}). */
    record FunctionCallItem(String id, String callId, String name, String namespace, String status,
                            String arguments, ToolCaller caller, JsonNode providerData)
            implements ModelItem, ToolCallItem, OutputModelItem {
        public FunctionCallItem {
            callId = Objects.requireNonNull(callId, "callId");
            name = Objects.requireNonNull(name, "name");
            status = TypesJson.checkEnum(status, "status", CALL_STATUSES);
            arguments = arguments == null ? "" : arguments;
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "function_call"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            node.put("name", name);
            TypesJson.putText(node, "namespace", namespace);
            TypesJson.putText(node, "status", status);
            node.put("arguments", arguments);
            if (caller != null) {
                node.set("caller", caller.toJson());
            }
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static FunctionCallItem fromJson(JsonNode node) {
            return new FunctionCallItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), TypesJson.requireText(node, "name"),
                    TypesJson.optText(node, "namespace"), TypesJson.optText(node, "status"),
                    TypesJson.optText(node, "arguments"), ToolCaller.fromJson(node.get("caller")),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** A reference to a tool by function name, produced by tool search. */
    record ToolReference(String functionName, String namespace) {
        public ToolReference {
            functionName = Objects.requireNonNull(functionName, "functionName");
        }

        public String type() { return "tool_reference"; }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("functionName", functionName);
            TypesJson.putText(node, "namespace", namespace);
            return node;
        }

        public static ToolReference fromJson(JsonNode node) {
            return new ToolReference(TypesJson.requireText(node, "functionName"),
                    TypesJson.optText(node, "namespace"));
        }
    }

    /** A tool search call ({@code tool_search_call}). Arguments are provider-defined. */
    record ToolSearchCallItem(String id, String callId, String call_id, String execution,
                              JsonNode arguments, String status, JsonNode providerData)
            implements ModelItem, ToolCallItem, OutputModelItem {
        public ToolSearchCallItem {
            execution = TypesJson.checkEnum(execution, "execution", TOOL_SEARCH_EXECUTION);
            arguments = TypesJson.copy(arguments);
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "tool_search_call"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            TypesJson.putText(node, "callId", callId);
            TypesJson.putText(node, "call_id", call_id);
            TypesJson.putText(node, "execution", execution);
            TypesJson.putNode(node, "arguments", arguments);
            TypesJson.putText(node, "status", status);
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ToolSearchCallItem fromJson(JsonNode node) {
            return new ToolSearchCallItem(TypesJson.optText(node, "id"),
                    TypesJson.optText(node, "callId"), TypesJson.optText(node, "call_id"),
                    TypesJson.optText(node, "execution"), TypesJson.optNode(node, "arguments"),
                    TypesJson.optText(node, "status"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** Tool search output ({@code tool_search_output}). Preserves the provider tool payloads losslessly. */
    record ToolSearchOutputItem(String id, String toolSearchAgentName, List<String> toolSearchMcpToolNames,
                                String callId, String call_id, String execution, String status,
                                List<JsonNode> tools, JsonNode providerData)
            implements ModelItem, OutputModelItem {
        public ToolSearchOutputItem {
            toolSearchMcpToolNames = toolSearchMcpToolNames == null ? List.of() : List.copyOf(toolSearchMcpToolNames);
            execution = TypesJson.checkEnum(execution, "execution", TOOL_SEARCH_EXECUTION);
            tools = tools == null ? List.of() : List.copyOf(tools);
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "tool_search_output"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            TypesJson.putText(node, "toolSearchAgentName", toolSearchAgentName);
            if (toolSearchMcpToolNames != null && !toolSearchMcpToolNames.isEmpty()) {
                ArrayNode namesNode = node.putArray("toolSearchMcpToolNames");
                toolSearchMcpToolNames.forEach(namesNode::add);
            }
            TypesJson.putText(node, "callId", callId);
            TypesJson.putText(node, "call_id", call_id);
            TypesJson.putText(node, "execution", execution);
            TypesJson.putText(node, "status", status);
            ArrayNode toolsNode = node.putArray("tools");
            tools.forEach(toolsNode::add);
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ToolSearchOutputItem fromJson(JsonNode node) {
            List<String> names = new ArrayList<>();
            JsonNode namesNode = node.get("toolSearchMcpToolNames");
            if (namesNode != null && namesNode.isArray()) {
                for (JsonNode name : namesNode) {
                    names.add(name.asText());
                }
            }
            List<JsonNode> tools = new ArrayList<>();
            JsonNode toolsNode = node.get("tools");
            if (toolsNode != null && toolsNode.isArray()) {
                for (JsonNode tool : toolsNode) {
                    tools.add(tool.deepCopy());
                }
            }
            return new ToolSearchOutputItem(TypesJson.optText(node, "id"),
                    TypesJson.optText(node, "toolSearchAgentName"), names,
                    TypesJson.optText(node, "callId"), TypesJson.optText(node, "call_id"),
                    TypesJson.optText(node, "execution"), TypesJson.optText(node, "status"),
                    tools, TypesJson.optNode(node, "providerData"));
        }
    }

    /** The result of a function tool call ({@code function_call_result}). */
    record FunctionCallResultItem(String id, String name, String namespace, String callId, String status,
                                  ToolCaller caller, JsonNode output, JsonNode providerData)
            implements ModelItem, OutputModelItem {
        public FunctionCallResultItem {
            name = Objects.requireNonNull(name, "name");
            callId = Objects.requireNonNull(callId, "callId");
            status = TypesJson.checkEnum(status, "status", CALL_STATUSES);
            output = TypesJson.copy(output);
            providerData = TypesJson.copy(providerData);
        }

        /** Builds a result whose output is a plain string. */
        public static FunctionCallResultItem ofString(String id, String name, String callId, String status, String text) {
            return new FunctionCallResultItem(id, name, null, callId, status, null,
                    TypesJson.mapper().getNodeFactory().textNode(text), null);
        }

        /** Builds a result whose output is a legacy tool output content block. */
        public static FunctionCallResultItem ofContent(String id, String name, String callId, String status,
                                                       Content.ToolCallOutputContent content) {
            return new FunctionCallResultItem(id, name, null, callId, status, null, content.toJson(), null);
        }

        /** Builds a result whose output is a list of structured {@code input_*} blocks. */
        public static FunctionCallResultItem ofStructured(String id, String name, String callId, String status,
                                                          List<Content.ToolCallStructuredOutput> outputs) {
            ArrayNode array = TypesJson.array();
            outputs.forEach(item -> array.add(item.toJson()));
            return new FunctionCallResultItem(id, name, null, callId, status, null, array, null);
        }

        @Override public String type() { return "function_call_result"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("name", name);
            TypesJson.putText(node, "namespace", namespace);
            node.put("callId", callId);
            node.put("status", status);
            if (caller != null) {
                node.set("caller", caller.toJson());
            }
            TypesJson.putNode(node, "output", output);
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static FunctionCallResultItem fromJson(JsonNode node) {
            return new FunctionCallResultItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "name"), TypesJson.optText(node, "namespace"),
                    TypesJson.requireText(node, "callId"), TypesJson.requireText(node, "status"),
                    ToolCaller.fromJson(node.get("caller")), TypesJson.optNode(node, "output"),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** A computer-use call ({@code computer_call}). Must carry an action or a non-empty actions list. */
    record ComputerUseCallItem(String id, String callId, String status, ComputerAction action,
                               List<ComputerAction> actions, JsonNode providerData)
            implements ModelItem, ToolCallItem, OutputModelItem {
        public ComputerUseCallItem {
            callId = Objects.requireNonNull(callId, "callId");
            status = TypesJson.checkEnum(status, "status", CALL_STATUSES);
            actions = actions == null ? List.of() : List.copyOf(actions);
            if (action == null && actions.isEmpty()) {
                throw new IllegalArgumentException("computer_call items must include action or actions.");
            }
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "computer_call"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            node.put("status", status);
            if (action != null) {
                node.set("action", action.toJson());
            }
            if (actions != null && !actions.isEmpty()) {
                ArrayNode actionsNode = node.putArray("actions");
                actions.forEach(item -> actionsNode.add(item.toJson()));
            }
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ComputerUseCallItem fromJson(JsonNode node) {
            JsonNode actionNode = node.get("action");
            ComputerAction action = actionNode == null || actionNode.isNull() ? null : ComputerAction.fromJson(actionNode);
            List<ComputerAction> actions = new ArrayList<>();
            JsonNode actionsNode = node.get("actions");
            if (actionsNode != null && actionsNode.isArray()) {
                for (JsonNode item : actionsNode) {
                    actions.add(ComputerAction.fromJson(item));
                }
            }
            return new ComputerUseCallItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), TypesJson.requireText(node, "status"),
                    action, actions, TypesJson.optNode(node, "providerData"));
        }
    }

    /** The result of a computer-use call ({@code computer_call_result}). */
    record ComputerCallResultItem(String id, String callId, Content.ComputerToolOutput output, JsonNode providerData)
            implements ModelItem {
        public ComputerCallResultItem {
            callId = Objects.requireNonNull(callId, "callId");
            output = Objects.requireNonNull(output, "output");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "computer_call_result"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            node.set("output", output.toJson());
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ComputerCallResultItem fromJson(JsonNode node) {
            return new ComputerCallResultItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), Content.ComputerToolOutput.fromJson(node.get("output")),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** A shell call ({@code shell_call}). */
    record ShellCallItem(String id, String callId, String status, ShellAction action,
                         ToolCaller caller, JsonNode providerData)
            implements ModelItem, ToolCallItem, OutputModelItem {
        public ShellCallItem {
            callId = Objects.requireNonNull(callId, "callId");
            status = TypesJson.checkEnum(status, "status", CALL_STATUSES);
            action = Objects.requireNonNull(action, "action");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "shell_call"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            TypesJson.putText(node, "status", status);
            node.set("action", action.toJson());
            if (caller != null) {
                node.set("caller", caller.toJson());
            }
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ShellCallItem fromJson(JsonNode node) {
            return new ShellCallItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), TypesJson.optText(node, "status"),
                    ShellAction.fromJson(node.get("action")), ToolCaller.fromJson(node.get("caller")),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** The result of a shell call ({@code shell_call_output}). */
    record ShellCallResultItem(String id, String callId, String status, Long maxOutputLength,
                               List<ShellCallOutputContent> output, ToolCaller caller, JsonNode providerData)
            implements ModelItem, OutputModelItem {
        public ShellCallResultItem {
            callId = Objects.requireNonNull(callId, "callId");
            status = TypesJson.checkEnum(status, "status", CALL_STATUSES);
            if (maxOutputLength != null && maxOutputLength < 0) {
                throw new IllegalArgumentException("maxOutputLength must be >= 0");
            }
            output = output == null ? List.of() : List.copyOf(output);
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "shell_call_output"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            TypesJson.putText(node, "status", status);
            if (maxOutputLength != null) {
                node.put("maxOutputLength", maxOutputLength);
            }
            ArrayNode outputNode = node.putArray("output");
            output.forEach(item -> outputNode.add(item.toJson()));
            if (caller != null) {
                node.set("caller", caller.toJson());
            }
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ShellCallResultItem fromJson(JsonNode node) {
            List<ShellCallOutputContent> output = new ArrayList<>();
            JsonNode outputNode = node.get("output");
            if (outputNode != null && outputNode.isArray()) {
                for (JsonNode item : outputNode) {
                    output.add(ShellCallOutputContent.fromJson(item));
                }
            }
            JsonNode maxOutputLength = node.get("maxOutputLength");
            return new ShellCallResultItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), TypesJson.optText(node, "status"),
                    maxOutputLength == null || maxOutputLength.isNull() ? null : maxOutputLength.asLong(),
                    output, ToolCaller.fromJson(node.get("caller")), TypesJson.optNode(node, "providerData"));
        }
    }

    /** An apply-patch call ({@code apply_patch_call}). */
    record ApplyPatchCallItem(String id, String callId, String status, ApplyPatchOperation operation,
                              ToolCaller caller, JsonNode providerData)
            implements ModelItem, ToolCallItem, OutputModelItem {
        public ApplyPatchCallItem {
            callId = Objects.requireNonNull(callId, "callId");
            status = TypesJson.checkEnum(status, "status", PATCH_CALL_STATUSES);
            operation = Objects.requireNonNull(operation, "operation");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "apply_patch_call"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            node.put("status", status);
            node.set("operation", operation.toJson());
            if (caller != null) {
                node.set("caller", caller.toJson());
            }
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ApplyPatchCallItem fromJson(JsonNode node) {
            return new ApplyPatchCallItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), TypesJson.requireText(node, "status"),
                    ApplyPatchOperation.fromJson(node.get("operation")), ToolCaller.fromJson(node.get("caller")),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** The result of an apply-patch call ({@code apply_patch_call_output}). */
    record ApplyPatchCallResultItem(String id, String callId, String status, String output,
                                    ToolCaller caller, JsonNode providerData)
            implements ModelItem, OutputModelItem {
        public ApplyPatchCallResultItem {
            callId = Objects.requireNonNull(callId, "callId");
            status = TypesJson.checkEnum(status, "status", PATCH_RESULT_STATUSES);
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "apply_patch_call_output"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("callId", callId);
            node.put("status", status);
            TypesJson.putText(node, "output", output);
            if (caller != null) {
                node.set("caller", caller.toJson());
            }
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ApplyPatchCallResultItem fromJson(JsonNode node) {
            return new ApplyPatchCallResultItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "callId"), TypesJson.requireText(node, "status"),
                    TypesJson.optText(node, "output"), ToolCaller.fromJson(node.get("caller")),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    // ------------------------------------------------------------------
    // Special items
    // ------------------------------------------------------------------

    /** A reasoning item ({@code reasoning}). */
    record ReasoningItem(String id, List<Content.InputText> content, List<Content.ReasoningText> rawContent,
                         JsonNode providerData) implements ModelItem, OutputModelItem {
        public ReasoningItem {
            content = content == null ? List.of() : List.copyOf(content);
            rawContent = rawContent == null ? List.of() : List.copyOf(rawContent);
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "reasoning"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            ArrayNode contentNode = node.putArray("content");
            content.forEach(item -> contentNode.add(item.toJson()));
            if (rawContent != null && !rawContent.isEmpty()) {
                ArrayNode rawNode = node.putArray("rawContent");
                rawContent.forEach(item -> rawNode.add(item.toJson()));
            }
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ReasoningItem fromJson(JsonNode node) {
            List<Content.InputText> content = new ArrayList<>();
            JsonNode contentNode = node.get("content");
            if (contentNode != null && contentNode.isArray()) {
                for (JsonNode item : contentNode) {
                    content.add(Content.InputText.fromJson(item));
                }
            }
            List<Content.ReasoningText> rawContent = new ArrayList<>();
            JsonNode rawNode = node.get("rawContent");
            if (rawNode != null && rawNode.isArray()) {
                for (JsonNode item : rawNode) {
                    rawContent.add(Content.ReasoningText.fromJson(item));
                }
            }
            return new ReasoningItem(TypesJson.optText(node, "id"), content, rawContent,
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** A compaction marker ({@code compaction}). Serializes snake_case {@code encrypted_content}/{@code created_by}. */
    record CompactionItem(String id, String encryptedContent, String createdBy, JsonNode providerData)
            implements ModelItem, OutputModelItem {
        public CompactionItem {
            encryptedContent = Objects.requireNonNull(encryptedContent, "encryptedContent");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "compaction"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("encrypted_content", encryptedContent);
            TypesJson.putText(node, "id", id);
            TypesJson.putText(node, "created_by", createdBy);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static CompactionItem fromJson(JsonNode node) {
            return new CompactionItem(TypesJson.optText(node, "id"),
                    TypesJson.requireText(node, "encrypted_content"), TypesJson.optText(node, "created_by"),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** A catch-all for items that are not part of the protocol ({@code unknown}). */
    record UnknownItem(String id, JsonNode providerData) implements ModelItem, OutputModelItem {
        public UnknownItem {
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "unknown"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            TypesJson.putText(node, "id", id);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static UnknownItem fromJson(JsonNode node) {
            return new UnknownItem(TypesJson.optText(node, "id"), TypesJson.optNode(node, "providerData"));
        }
    }

    // ------------------------------------------------------------------
    // Parsing helpers
    // ------------------------------------------------------------------

    /**
     * Parses a protocol item by its {@code role} (messages) or {@code type} discriminator.
     * Missing role/type raises {@link IllegalArgumentException}.
     */
    /**
     * Public decoding entry for callers outside this package: parses one protocol item from its
     * JSON form by {@code role} or {@code type}.
     */
    public static ModelItem decode(JsonNode node) {
        return fromJson(node);
    }

    static ModelItem fromJson(JsonNode node) {
        String role = TypesJson.optText(node, "role");
        if (role != null) {
            switch (role) {
                case "system": return SystemMessageItem.fromJson(node);
                case "assistant": return AssistantMessageItem.fromJson(node);
                case "user": return UserMessageItem.fromJson(node);
                default:
                    throw new IllegalArgumentException("Unknown message role: " + role);
            }
        }
        String type = TypesJson.requireText(node, "type");
        switch (type) {
            case "program": return ProgramCallItem.fromJson(node);
            case "program_output": return ProgramCallResultItem.fromJson(node);
            case "hosted_tool_call": return HostedToolCallItem.fromJson(node);
            case "function_call": return FunctionCallItem.fromJson(node);
            case "tool_search_call": return ToolSearchCallItem.fromJson(node);
            case "tool_search_output": return ToolSearchOutputItem.fromJson(node);
            case "function_call_result": return FunctionCallResultItem.fromJson(node);
            case "computer_call": return ComputerUseCallItem.fromJson(node);
            case "computer_call_result": return ComputerCallResultItem.fromJson(node);
            case "shell_call": return ShellCallItem.fromJson(node);
            case "shell_call_output": return ShellCallResultItem.fromJson(node);
            case "apply_patch_call": return ApplyPatchCallItem.fromJson(node);
            case "apply_patch_call_output": return ApplyPatchCallResultItem.fromJson(node);
            case "reasoning": return ReasoningItem.fromJson(node);
            case "compaction": return CompactionItem.fromJson(node);
            case "unknown": return UnknownItem.fromJson(node);
            case "message": return fromMessageRole(node);
            default:
                throw new IllegalArgumentException("Unknown model item type: " + type);
        }
    }

    /** Parses a message item that carries {@code type: "message"} (no {@code role}). */
    static ModelItem fromMessageRole(JsonNode node) {
        String role = TypesJson.optText(node, "role");
        if (role == null) {
            throw new IllegalArgumentException("Message item requires a role");
        }
        return fromJson(node);
    }
}
