package io.agenticbox.types;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Construction and JSON round-trip tests for {@link JsonSchemaDefinition}. */
class JsonSchemaDefinitionTest {

    @Test
    void jsonSchemaDefinitionRoundTrips() {
        ObjectNode city = TypesJson.object();
        city.put("type", "string");
        var schema = new JsonSchemaDefinition.JsonObjectSchema(
                Map.of("city", city), List.of("city"), false, "Find weather");
        var definition = new JsonSchemaDefinition("get_weather", true, schema);

        assertEquals("json_schema", definition.type());
        ObjectNode json = definition.toJson();
        assertEquals("get_weather", json.path("name").asText());
        assertEquals(true, json.path("strict").asBoolean());
        assertEquals("object", json.path("schema").path("type").asText());
        assertEquals(false, json.path("schema").path("additionalProperties").asBoolean());
        assertEquals("city", json.path("schema").path("required").path(0).asText());

        var parsed = JsonSchemaDefinition.fromJson(json);
        assertEquals(definition, parsed);
    }

    @Test
    void nonStrictSchemaDefaultsAdditionalPropertiesTrueOnParse() {
        ObjectNode json = TypesJson.object();
        json.put("type", "object");
        json.putArray("required");
        json.put("additionalProperties", true);
        ObjectNode schemaNode = TypesJson.object();
        schemaNode.put("type", "object");
        schemaNode.putArray("required");
        schemaNode.put("additionalProperties", true);
        json.set("schema", schemaNode);
        json.put("name", "tool");
        json.put("strict", false);

        var parsed = JsonSchemaDefinition.fromJson(json);
        assertEquals("tool", parsed.name());
        assertEquals(false, parsed.strict());
        assertEquals(true, parsed.schema().additionalProperties());
    }
}
