package io.agenticbox.testing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;

/**
 * Item builders for scripted-model tests mirroring {@code assistantMessage} and
 * {@code functionCall} in {@code src/testing/scriptedModel.ts}.
 *
 * <p>{@code assistantMessage} returns a compact text {@code Model.Item} or a structured
 * message envelope with an {@code output_text} content part; {@code functionCall} returns a
 * tool-call item whose data is the parsed arguments JSON. The TypeScript
 * {@code namespace}/{@code providerData} options have no JVM {@link Model.Item} fields and are
 * deliberately omitted from the option records.
 */
public final class ScriptedModelHelpers {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ScriptedModelHelpers() {}

    /** {@code AssistantMessageOptions} mirroring {@code src/testing/scriptedModel.ts}. */
    public record AssistantMessageOptions(String id, String phase, JsonNode providerData) {
        public AssistantMessageOptions {
            providerData = providerData == null ? null : providerData.deepCopy();
        }

        @Override
        public JsonNode providerData() {
            return providerData == null ? null : providerData.deepCopy();
        }

        public static AssistantMessageOptions of(String id, String phase, JsonNode providerData) {
            return new AssistantMessageOptions(id, phase, providerData);
        }
    }

    /**
     * {@code FunctionCallOptions} mirroring {@code src/testing/scriptedModel.ts}. The
     * TypeScript {@code namespace}/{@code providerData} fields are not representable on the
     * JVM {@code Model.Item} and are omitted.
     */
    public record FunctionCallOptions(String callId, String id) {
        public FunctionCallOptions {
            if (callId == null || callId.isBlank()) {
                throw new IllegalArgumentException("callId is required");
            }
        }

        public static FunctionCallOptions of(String callId, String id) {
            return new FunctionCallOptions(callId, id);
        }
    }

    /** Creates a compact assistant text message. */
    public static Model.Item assistantMessage(String text) {
        return Model.Item.assistant(Agent.json(text));
    }

    /** Creates a structured assistant message with an explicit id. */
    public static Model.Item assistantMessage(String text, String id) {
        return assistantMessage(text, AssistantMessageOptions.of(id, null, null));
    }

    /** Creates a structured assistant message with an explicit id and {@code phase}. */
    public static Model.Item assistantMessage(String text, String id, String phase) {
        return assistantMessage(text, AssistantMessageOptions.of(id, phase, null));
    }

    /**
     * Creates a structured assistant message envelope ({@code type: 'message'},
     * {@code role: 'assistant'}, {@code status: 'completed'}) with an optional {@code id},
     * {@code phase} and {@code providerData}.
     */
    public static Model.Item assistantMessage(String text, AssistantMessageOptions options) {
        AssistantMessageOptions opts = options == null ? AssistantMessageOptions.of(null, null, null) : options;
        JsonNodeFactory factory = JsonNodeFactory.instance;
        ObjectNode node = factory.objectNode();
        node.put("type", "message");
        node.put("role", "assistant");
        node.put("status", "completed");
        if (opts.id() != null) {
            node.put("id", opts.id());
        }
        if (opts.phase() != null) {
            node.put("phase", opts.phase());
        }
        ArrayNode content = node.putArray("content");
        ObjectNode part = content.addObject();
        part.put("type", "output_text");
        part.put("text", text);
        if (opts.providerData() != null) {
            node.set("providerData", opts.providerData());
        }
        return Model.Item.assistant(node);
    }

    /** Creates a completed function-call item with JSON arguments. */
    public static Model.Item functionCall(String name, JsonNode arguments, String callId) {
        return new Model.Item(Model.Kind.TOOL_CALL, callId, name, arguments);
    }

    /** Creates a completed function-call item with an explicit item id. */
    public static Model.Item functionCall(String name, JsonNode arguments, String callId, String id) {
        return new Model.Item(Model.Kind.TOOL_CALL, id != null ? id : callId, name, arguments);
    }

    /** Creates a completed function-call item from {@code FunctionCallOptions}. */
    public static Model.Item functionCall(String name, JsonNode arguments, FunctionCallOptions options) {
        if (options == null) {
            throw new IllegalArgumentException("options is required");
        }
        return functionCall(name, arguments, options.callId(), options.id());
    }

    /** Creates a completed function-call item, parsing the arguments JSON. */
    public static Model.Item functionCall(String name, String argumentsJson, String callId) {
        try {
            return functionCall(name, JSON.readTree(argumentsJson), callId);
        } catch (Exception failure) {
            throw new IllegalArgumentException("Invalid function-call arguments JSON", failure);
        }
    }

    /** Creates a completed function-call item with an explicit item id, parsing the arguments JSON. */
    public static Model.Item functionCall(String name, String argumentsJson, String callId, String id) {
        try {
            return functionCall(name, JSON.readTree(argumentsJson), callId, id);
        } catch (Exception failure) {
            throw new IllegalArgumentException("Invalid function-call arguments JSON", failure);
        }
    }
}
