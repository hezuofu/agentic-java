package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import io.agenticbox.types.ModelItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Carries protocol items ({@link ModelItem}) through the runner's legacy {@link Model.Item} pipeline
 * and back.
 *
 * <p>The reference runner works on {@code AgentInputItem} (protocol items) end to end, so items the
 * legacy vocabulary has no name for — reasoning, compaction, tool search, hosted and programmatic
 * calls — stay typed all the way through. The JVM runner uses the five legacy kinds instead, which is
 * why those item families cannot be represented at all today. This bridge closes that gap without
 * changing any dispatch path: every protocol item keeps its exact JSON in {@code data}, so decoding
 * it again yields the same typed item, and {@link Model.Kind#OTHER} marks the ones that are not
 * messages or function calls.</p>
 *
 * <p>Mapping rules, matching how the provider adapters read a legacy item:</p>
 * <ul>
 *   <li>{@code system}/{@code assistant}/{@code user} messages become {@link Model.Kind#SYSTEM},
 *       {@link Model.Kind#ASSISTANT} and {@link Model.Kind#USER}. The legacy shape cannot hold a
 *       message id, so it stays in {@code data}.</li>
 *   <li>{@code function_call} becomes {@link Model.Kind#TOOL_CALL} and
 *       {@code function_call_result} becomes {@link Model.Kind#TOOL_RESULT}, both keyed by the
 *       protocol call id, which is what the runner correlates on.</li>
 *   <li>Everything else becomes {@link Model.Kind#OTHER} and is handed back untouched.</li>
 * </ul>
 */
public final class ItemBridge {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ItemBridge() {
    }

    /** Projects one protocol item onto the legacy item the runner's dispatch understands. */
    public static Model.Item toLegacy(ModelItem item) {
        Objects.requireNonNull(item, "item");
        JsonNode json = item.toJson();
        return switch (item.type()) {
            case "message" -> switch (messageRole(item)) {
                case "system" -> new Model.Item(Model.Kind.SYSTEM, null, null, json);
                case "assistant" -> new Model.Item(Model.Kind.ASSISTANT, null, null, json);
                case "user" -> new Model.Item(Model.Kind.USER, null, null, json);
                default -> new Model.Item(Model.Kind.OTHER, null, null, json);
            };
            // Only the two function-tool frames carry a call id and a tool name in the legacy shape;
            // resolving them lazily keeps every other item free of those fields.
            case "function_call" -> new Model.Item(Model.Kind.TOOL_CALL, callId(item),
                    requireName(item, json), json);
            case "function_call_result" -> new Model.Item(Model.Kind.TOOL_RESULT, callId(item),
                    requireName(item, json), json);
            default -> new Model.Item(Model.Kind.OTHER, null, null, json);
        };
    }

    /** Projects a legacy item back onto its protocol form, refusing one that carries no JSON. */
    public static ModelItem toProtocol(Model.Item item) {
        Objects.requireNonNull(item, "item");
        JsonNode data = item.data();
        if (data == null || !data.isObject()) {
            throw new IllegalArgumentException("Legacy item carries no protocol payload: " + item.kind());
        }
        return ModelItem.decode(data);
    }

    /**
     * Reads a legacy item as protocol JSON without insisting on a typed decode: a raw JSON node that
     * already carries a protocol {@code type} is returned as-is, and the plain legacy shapes are
     * synthesised into the record they came from.
     *
     * <p>This is the seam the item-shaping helpers use, since they only care about {@code type},
     * {@code callId}, {@code caller} and {@code providerData}. A message loses the distinction
     * between a text payload and a content-block list, but nothing in those helpers reads message
     * content. Items that carry neither a protocol payload nor a legacy shape keep only their type,
     * so no helper mistakes them for a call or a result.</p>
     */
    public static JsonNode protocolJson(Model.Item item) {
        Objects.requireNonNull(item, "item");
        JsonNode data = item.data();
        if (data != null && data.isObject() && data.path("type").isTextual()) {
            return data;
        }
        var node = MAPPER.createObjectNode();
        switch (item.kind()) {
            case SYSTEM -> node.put("type", "message").put("role", "system");
            case USER -> node.put("type", "message").put("role", "user");
            case ASSISTANT -> node.put("type", "message").put("role", "assistant");
            case TOOL_CALL -> {
                node.put("type", "function_call").put("callId", item.id()).put("name", item.name());
                if (data != null) node.set("arguments", data);
                return node;
            }
            case TOOL_RESULT -> {
                node.put("type", "function_call_result").put("callId", item.id())
                        .put("name", item.name());
                if (data != null) node.set("output", data);
                return node;
            }
            default -> node.put("type", "unknown");
        }
        if (data != null) node.set("content", data);
        return node;
    }

    public static List<Model.Item> toLegacy(List<? extends ModelItem> items) {
        if (items == null) return List.of();
        var projected = new ArrayList<Model.Item>(items.size());
        for (var item : items) projected.add(toLegacy(item));
        return List.copyOf(projected);
    }

    public static List<ModelItem> toProtocol(List<Model.Item> items) {
        if (items == null) return List.of();
        var projected = new ArrayList<ModelItem>(items.size());
        for (var item : items) projected.add(toProtocol(item));
        return List.copyOf(projected);
    }

    private static String callId(ModelItem item) {
        JsonNode json = item.toJson();
        String callId = json.path("callId").isTextual() ? json.path("callId").textValue() : null;
        if (callId == null || callId.isBlank()) {
            throw new IllegalArgumentException("Tool item without a call id: " + item.type());
        }
        return callId;
    }

    private static String requireName(ModelItem item, JsonNode json) {
        String name = json.path("name").isTextual() ? json.path("name").textValue() : null;
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Tool item without a tool name: " + item.type());
        }
        return name;
    }

    private static String messageRole(ModelItem item) {
        JsonNode json = item.toJson();
        String role = json.path("role").isTextual() ? json.path("role").textValue() : null;
        return role == null ? "" : role;
    }
}
