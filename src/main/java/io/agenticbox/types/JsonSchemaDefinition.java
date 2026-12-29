package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Wrapper around a JSON schema used for describing tool parameters. Mirrors the TypeScript
 * {@code JsonSchemaDefinition} from {@code types/helpers.ts}:
 *
 * <pre>{ type: 'json_schema', name, strict, schema }</pre>
 */
public record JsonSchemaDefinition(String name, boolean strict, JsonObjectSchema schema) {

    public JsonSchemaDefinition {
        name = Objects.requireNonNull(name, "name");
        schema = Objects.requireNonNull(schema, "schema");
    }

    public String type() {
        return "json_schema";
    }

    public ObjectNode toJson() {
        ObjectNode node = TypesJson.object();
        node.put("type", type());
        node.put("name", name);
        node.put("strict", strict);
        node.set("schema", schema.toJson());
        return node;
    }

    public static JsonSchemaDefinition fromJson(JsonNode node) {
        return new JsonSchemaDefinition(TypesJson.requireText(node, "name"),
                node.path("strict").asBoolean(), JsonObjectSchema.fromJson(node.get("schema")));
    }

    /**
     * A JSON object schema ({@code type: 'object'}) with {@code properties}, {@code required},
     * {@code additionalProperties} and an optional {@code description}. Mirrors the TypeScript
     * {@code JsonObjectSchema} strict/non-strict union.
     */
    public record JsonObjectSchema(Map<String, JsonNode> properties, List<String> required,
                                   boolean additionalProperties, String description) {

        public JsonObjectSchema {
            properties = properties == null ? Map.of() : copyProperties(properties);
            required = required == null ? List.of() : List.copyOf(required);
        }

        public JsonObjectSchema(Map<String, JsonNode> properties, List<String> required, boolean additionalProperties) {
            this(properties, required, additionalProperties, null);
        }

        public String type() {
            return "object";
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            ObjectNode propertiesNode = node.putObject("properties");
            properties.forEach((name, value) -> propertiesNode.set(name, value.deepCopy()));
            ArrayNode requiredNode = node.putArray("required");
            required.forEach(requiredNode::add);
            node.put("additionalProperties", additionalProperties);
            TypesJson.putText(node, "description", description);
            return node;
        }

        public static JsonObjectSchema fromJson(JsonNode node) {
            Map<String, JsonNode> properties = new LinkedHashMap<>();
            JsonNode propertiesNode = node.get("properties");
            if (propertiesNode != null && propertiesNode.isObject()) {
                propertiesNode.fields().forEachRemaining(entry ->
                        properties.put(entry.getKey(), entry.getValue().deepCopy()));
            }
            List<String> required = new ArrayList<>();
            JsonNode requiredNode = node.get("required");
            if (requiredNode != null && requiredNode.isArray()) {
                for (JsonNode item : requiredNode) {
                    required.add(item.asText());
                }
            }
            boolean additionalProperties = node.path("additionalProperties").asBoolean(true);
            return new JsonObjectSchema(properties, required, additionalProperties,
                    TypesJson.optText(node, "description"));
        }

        private static Map<String, JsonNode> copyProperties(Map<String, JsonNode> source) {
            Map<String, JsonNode> copy = new LinkedHashMap<>();
            source.forEach((name, value) -> copy.put(name, value.deepCopy()));
            return Map.copyOf(copy);
        }
    }
}
